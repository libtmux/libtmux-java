"""Move a ticket across three tmux panes and recover the board after shutdown."""

# /// script
# requires-python = ">=3.12"
# ///

import argparse
import json
import os
import shlex
import sqlite3
import subprocess
import sys
import time
from contextlib import closing
from pathlib import Path
from tempfile import TemporaryDirectory

SESSION = "parcel-board"
QUEUES = ("waiting", "assigned", "sent")
ROOT = Path("/tmp/libtmux-java-dev")
PYTHON = Path(sys.executable).resolve()


def connect(state: Path) -> sqlite3.Connection:
    return sqlite3.connect(state / "parcels.sqlite")


def monitor(state: Path, queue: str) -> None:
    with closing(connect(state)) as db:
        previous = None
        while True:
            tickets = db.execute(
                "SELECT id, destination FROM parcel WHERE queue = ? ORDER BY id",
                (queue,),
            ).fetchall()
            if tickets != previous:
                print(f"\033[2J\033[H{queue.upper()}")
                for number, destination in tickets:
                    print(f"#{number} {destination}")
                print(f"COUNT {len(tickets)}", flush=True)
                previous = tickets
            time.sleep(0.1)


def plan(state: Path, snapshot: Path | None = None) -> Path:
    target = state / "board.json"
    if snapshot is None:
        document: object = {
            "session_name": SESSION,
            "start_directory": str(state),
            "options": {"default-shell": "/bin/sh"},
            "windows": [
                {
                    "window_name": "queues",
                    "layout": "even-horizontal",
                    "panes": [{}, {}, {}],
                }
            ],
        }
    else:
        document = json.loads(snapshot.read_text(encoding="utf-8"))
    if not isinstance(document, dict):
        raise TypeError("Expected a workspace object")
    windows = document.get("windows")
    if (
        not isinstance(windows, list)
        or len(windows) != 1
        or not isinstance(windows[0], dict)
    ):
        raise ValueError("Expected one board window")
    panes = windows[0].get("panes")
    if not isinstance(panes, list) or len(panes) != len(QUEUES):
        raise ValueError("Expected three board panes")
    # This board assigns one queue to each pane in the captured pane order.
    for queue, pane in zip(QUEUES, panes, strict=True):
        if not isinstance(pane, dict):
            raise TypeError("Expected a board pane object")
        argv = [
            str(PYTHON),
            "-I",
            str(Path(__file__).resolve()),
            "monitor",
            str(state),
            queue,
        ]
        pane.pop("shell_command", None)
        pane["shell"] = "exec " + shlex.join(argv)
    target.write_text(json.dumps(document), encoding="utf-8")
    return target


def command(
    *argv: str, check: bool = True, env: dict[str, str] | None = None
) -> subprocess.CompletedProcess[str]:
    return subprocess.run(
        argv, capture_output=True, text=True, check=check, timeout=10, env=env
    )


def wait_for_board(
    socket: Path, counts: tuple[int, int, int], ticket_queue: str
) -> tuple[list[str], list[str]]:
    endpoint = ("tmux", "-N", "-S", str(socket))
    positions = command(
        *endpoint,
        "list-panes",
        "-t",
        SESSION,
        "-F",
        "#{pane_id} #{pane_left} #{pane_top} #{pane_width} #{pane_height}",
    ).stdout.splitlines()
    pane_ids = [row.split()[0] for row in positions]
    rectangles = [row.split(maxsplit=1)[1] for row in positions]
    deadline = time.monotonic() + 3
    while True:
        screens = [
            command(*endpoint, "capture-pane", "-p", "-t", pane)
            .stdout.strip()
            .splitlines()
            for pane in pane_ids
        ]
        if len(screens) == len(QUEUES) and all(
            queue.upper() in screen
            and f"COUNT {count}" in screen
            and ("#2 Granite yard" in screen) == (queue == ticket_queue)
            for queue, count, screen in zip(QUEUES, counts, screens, strict=True)
        ):
            return rectangles, ["\n".join(screen) for screen in screens]
        if time.monotonic() >= deadline:
            headers = [screen[0] if screen else "(empty)" for screen in screens]
            raise ValueError(
                f"Expected ticket #2 in {ticket_queue} and counts {counts}. "
                f"Pane headers were {headers!r}."
            )
        time.sleep(0.1)


def run_board(state: Path, snapshot_only: bool) -> None:
    socket = state / "tmux"
    endpoint = ("tmux", "-N", "-S", str(socket))

    environment = os.environ | {
        "PATH": os.pathsep.join((str(PYTHON.parent), os.environ.get("PATH", ""))),
        "COLUMNS": "80",
        "LINES": "24",
        "TMUXP_DETECT_TERMINAL_SIZE": "1",
    }
    environment.pop("PYTHONSTARTUP", None)

    def workspace(action: str, *arguments: str) -> None:
        command(
            "tmux-workspace", action, "-S", str(socket), *arguments, env=environment
        )

    with closing(connect(state)) as db, db:
        db.execute(
            "CREATE TABLE parcel (id INTEGER PRIMARY KEY, destination TEXT, queue TEXT)"
        )
        db.executemany(
            "INSERT INTO parcel VALUES (?, ?, 'waiting')",
            enumerate(("Lime quay", "Granite yard", "Amber depot", "Birch pier"), 1),
        )
    snapshot = state / "frozen.json"
    try:
        workspace("load", str(plan(state)), "-d", "-f", "/dev/null")
        wait_for_board(socket, (4, 0, 0), "waiting")
        with closing(connect(state)) as db, db:
            db.execute("UPDATE parcel SET queue = 'assigned' WHERE id = 2")
        wait_for_board(socket, (3, 1, 0), "assigned")
        with closing(connect(state)) as db, db:
            db.execute("UPDATE parcel SET queue = 'sent' WHERE id = 2")
        command(*endpoint, "select-layout", "-t", SESSION, "even-vertical")
        before = wait_for_board(socket, (3, 0, 1), "sent")
        print("Ticket #2 moved from WAITING through ASSIGNED to SENT.", flush=True)
        workspace(
            "freeze",
            SESSION,
            "--workspace-format",
            "json",
            "--save-to",
            str(snapshot),
        )
        command(*endpoint, "kill-server")
        if command(*endpoint, "list-sessions", check=False).returncode == 0:
            raise ValueError("The original tmux server is still running")
        print("Stopped the original tmux server.", flush=True)

        restore = snapshot if snapshot_only else plan(state, snapshot)
        workspace("load", str(restore), "-d", "-f", "/dev/null")
        after = wait_for_board(socket, (3, 0, 1), "sent")
        if before != after:
            raise ValueError("The restored pane sizes, positions or screens differ")
        print("Restored the saved layout and all three screens.", *after[1], sep="\n\n")
    finally:
        command(*endpoint, "kill-server", check=False)


def main() -> int:
    if len(sys.argv) == 4 and sys.argv[1] == "monitor":
        monitor(Path(sys.argv[2]), sys.argv[3])
        return 0
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--snapshot-only",
        action="store_true",
        help="Try a cold restart without the board's launch commands.",
    )
    args = parser.parse_args()
    try:
        ROOT.mkdir(parents=True, exist_ok=True)
        with TemporaryDirectory(prefix="parcel-", dir=ROOT) as directory:
            run_board(Path(directory), args.snapshot_only)
    except subprocess.CalledProcessError as exc:
        print(exc.stderr.strip() or str(exc), file=sys.stderr)
        return 1
    except (OSError, TypeError, ValueError, subprocess.TimeoutExpired) as exc:
        print(exc, file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
