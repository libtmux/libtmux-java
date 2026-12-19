# Recover a parcel board

Parcel Relay displays waiting, assigned and sent parcels in three tmux panes.
Each monitor reads the same SQLite database. A separate connection moves
ticket `#2` from waiting through assigned to sent.

Build `tmux-workspace` and put it on `PATH` as shown in the
[workspace CLI quick start][quick-start]. From the repository root, run
the [example program][board] with `uv`:

```console
$ uv run libtmux-workspace-cli/examples/parcel_board.py
```

The program changes the live layout, runs [`freeze`][freeze], and stops the
private tmux server. It adds the monitor launch commands to the saved panes
and [loads][load] that workspace on the unused socket. It checks the same pane
positions and screen contents, with ticket `#2` still in `SENT` and queue
counts of `3`, `0`, and `1`.

The frozen file supplies the layout, pane directories and focus. The program
supplies the Python script path, database directory and queue argument each
pane needs. SQLite holds the tickets across the server restart.

Try starting from the frozen file alone:

```console
$ uv run libtmux-workspace-cli/examples/parcel_board.py --snapshot-only
```

The panes start Python without the monitor arguments. The program exits
with status `1` when it cannot find the restored screens. Both runs remove
the private server and scratch state from `/tmp/libtmux-java-dev/`.

[board]: ../../libtmux-workspace-cli/examples/parcel_board.py
[freeze]: https://libtmux.org/en/java/latest/workspace/cli/freeze/
[load]: https://libtmux.org/en/java/latest/workspace/cli/load/
[quick-start]: ../../libtmux-workspace-cli/README.md#quick-start
