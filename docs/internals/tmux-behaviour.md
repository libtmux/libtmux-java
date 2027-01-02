# tmux behaviour this library codes around

Facts about tmux's own commands, measured against the supported version range
(tmux 3.3a through 3.8 unless a row says otherwise), that the implementation
relies on and that are not self-evident from the tmux manual. A decision that
weighs alternatives belongs in [`docs/decisions/`](../decisions/) instead;
this page is measurements, kept reachable because source comments cite them.

## Executable version banners on tmux 3.3a

tmux 3.3a prints the configured executable's basename before its version.
Copies and symlinks named `opaque client` and `opaque-link` report
`opaque client 3.3a` and `opaque-link 3.3a`. The cold-start version check
accepts that exact basename or the canonical `tmux` prefix, followed by a
complete version token. Daemon reports remain bare version tokens.

## Soft-wrapped capture rows

On tmux 3.3a and 3.7c, `capture-pane -p` inserts a newline where terminal
output wraps across screen rows. With a 70-character prefix in an 80-column
pane, `batch-first-marker` is captured as `batch-firs\nt-marker` despite
arriving intact. `capture-pane -p -J` joins those rows without joining hard
line breaks; typing tests use it when checking delivered text.

## break-pane on tmux 3.7

`break-pane` gets automatic window naming wrong in two opposite, silent ways,
on 3.7 only:

| invocation | tmux 3.7 result | every other lane |
| --- | --- | --- |
| `break-pane -d -s <pane>` (no `-n`) | server exits; every session on the socket is gone | window named from `#{pane_current_command}` |
| `break-pane -d -n distinctive -s <pane>` | success, but the window is named `zsh`, not `distinctive` | window named `distinctive` |

The workaround is to always pass `-n`. When no name was requested, the name
supplied is `#{pane_current_command}` — what every healthy lane picks by
itself — and when a name was requested on 3.7, the window is renamed
afterwards, since tmux takes the name, discards it, and reports success
anyway. A verification that supplies a name equal to what tmux would have
chosen anyway cannot detect the second failure mode.

## split-window flags across releases

| flag | 3.3a | 3.4 | 3.5–3.6 | 3.7+ |
| --- | --- | --- | --- | --- |
| `-v -h -b -l -f -Z -c -e` | yes | yes | yes | yes |
| `-p` (percentage) | yes | **broken** (`size missing`, an upstream typo reading the wrong flag) | yes | yes |
| `-E -k -m -s -S -R` | no | no | no | yes |

Only `-l` (accepting a cell count or a `N%` percentage) is exposed; `-p` is
never emitted, both because of the 3.4 defect and because `-l` already covers
percentages on every lane. Empty (`-E`) and a command are mutually exclusive —
tmux rejects the pair outright, `command cannot be given for empty pane` — and
that exclusivity is encoded in the type of `SplitSpec` rather than left to a
runtime check. An empty pane still reports a `pane_current_command` matching
what an ordinary pane would run; only `pane_pid` (`0` for an empty pane) tells
the two apart. `pane_current_path`, read from the creating command's own
`-P -F` output, answers before the pane's shell exists and is stale; any
attribute of a just-created pane must come from a later read.

## new-window and new-session across releases

`new-window` and `new-session` have not gained or lost a flag across the
supported range — the version-gated concerns are behavioral, not syntactic:

- **A relative `-c` is resolved against the requesting client's directory.**
  `new-window`, `split-window`, `new-session` and `respawn-pane` share the
  spawn code, so all four do this. An absolute directory is honored on every
  release, and every directory is sent absolute, resolved against the calling
  process, so the start directory never depends on where the server was
  started.
- **`new-session -x/-y` size a detached session** on every supported release.
- **`new-window -S` (reuse-if-named) reports nothing.** It correctly selects
  the existing window rather than making a second one, but its `-P -F`
  template expands to the empty string on every lane. The window has to be
  found by a follow-up lookup rather than trusted from the creating command's
  own report.
- **`new-session -A` (attach-if-exists) is not exposed.** It performs an
  attach, and an attach needs a terminal (`open terminal failed: not a
  terminal` under `-d`, on every lane). Checking whether the session exists
  and creating it if not works from any process, with or without a tty.

## Pane modes without a client

Every mode a pane can be put into (`copy-mode`, `clock-mode`, `choose-tree`,
`customize-mode`) sets `#{pane_mode}` and works with no client attached; a
client only renders it once one arrives. `choose-buffer` and `choose-client`
report no mode change when there is nothing to choose (no buffers, or no
attached client) rather than failing — exit status cannot tell "opened" from
"declined", only `#{pane_mode}` can. `copy-mode -q` leaves any of these modes,
including a clock; `send-keys -X cancel` does not, because `-X` dispatches
through a client's key table and a clock takes no such commands.
`display-panes` and `display-popup` require an attached client on every lane
and are not exposed for that reason, the same as `new-session -A` above.

## A pane is named `tmux` until its shell starts

Between fork and exec the process in a pane's terminal is the server's own
copy, so `#{pane_current_command}` reads `tmux`. Reading it straight after
`new-session -d` returned `tmux` in 3 of 150 attempts on tmux 3.8a, one tmux
invocation per read on an idle host, and a loaded CI runner widens the window.
A caller that must know the pane's program, as `Pane.run` and the MCP
`run_shell_command` must to check for a POSIX shell, waits for another name
(`PaneCommand.awaitShellStart`) rather than trusting the first read.

## run-shell output is missing on 3.3a and 3.4 only

Reading what `run-shell` printed silently reports nothing on 3.3a and 3.4, and
works from 3.5 onward — never intermittent, and the exit status and the
command's real effect are correct throughout. This is a gap at the start of the
supported range, not a floor, so the library exposes two methods: one that runs
a command for effect (works everywhere) and one that runs it and returns its
output (refuses on 3.3a and 3.4, rather than returning an empty list that would
be indistinguishable from a command that printed nothing there).

## A hook's job answers for the command it follows

A `run-shell` in a user's hook, such as `after-new-session`, belongs to the
client whose command set the hook off. tmux takes the job's exit status for
that client's, 0 included, and from 3.5 prints the job's output into the
client's own
([`cmd-run-shell.c` at 3.3a](https://github.com/tmux/tmux/blob/3.3a/cmd-run-shell.c#L257-L262),
[`cmd-run-shell.c` at 3.8](https://github.com/tmux/tmux/blob/3.8/cmd-run-shell.c#L78-L99),
[`cmd-run-shell.c` at 3.8](https://github.com/tmux/tmux/blob/3.8/cmd-run-shell.c#L291-L296)).
The commands of the group all run. With `after-new-session` or
`after-set-option` set to `run-shell "exit 1"`, a group that started a program
exited 1 on 3.3a and 3.8, and the program ran.

`Program`'s start therefore has its group print a line of its own that begins
with a word only this start knows, and looks for that line whatever the exit
status is.
A command that fails removes the rest of its group, so the line is there only
when every command before it ran
([`cmd-queue.c` at 3.8](https://github.com/tmux/tmux/blob/3.8/cmd-queue.c#L752-L757)).

A hook can print that line once more, for a pane of the user's:
`set-hook -g after-new-session "display-message -p -t mine '#{E:hook_flag_F}'"`
does. When tmux then cuts its own line short, or prints an empty one, the line
that names the user's pane is the only whole one. A start that believed it put
the program in the user's pane, and removed that pane at the end. `Program`
therefore takes no line where two differ. It also has tmux replace what the
pane holds only while `pane_start_command` is the placeholder's, from its first
word to its last. Where it is not, the start fails, removes nothing, and names
the session it may have left.

The hook runs between two commands of the group, and while its job runs, the
pane's own program goes on, and so do other clients. With `after-capture-pane`
set to `run-shell 'sleep 0.6'`, rows that were read after the pane's state were
not the rows that state was about: hundreds were missing, or they were those of
another client's `respawn-pane`, in each of 6 and 5 runs on 3.3a and 3.8b.
`Program.screen` therefore reads the pane's state before the rows and again
after them, and calls the rows whole only if the two are the same.

## find-window is a chooser, not a search

`find-window` opens the window browser narrowed to what matched; it does not
select a window, and a query that matches nothing still opens the (empty)
browser with no error and no distinguishing exit status. It is exposed as a
filtered chooser, not as a search, so a caller who needs to know whether
anything matched filters a capture instead.

## select-layout can crash the server, on 3.3a only

On tmux 3.3a, an unknown layout without a hexadecimal checksum prefix can
end the server and every session on its socket. `layout_parse` leaves the
error cause unset on that path; upstream commit
[`f10854cf`](https://github.com/tmux/tmux/commit/f10854cfc5e43f646b02b3031bfc4bc3f5f6c513)
initializes it, first released in 3.4. A bad checksum already reports an error
on 3.3a.

Typed layouts validate built-in names and serialized geometry and checksums.
Literal `select-layout` commands also validate operands before every batch
effect on 3.3a. The check accepts built-in prefixes such as `tile`, skips
operands ignored by `-n`, `-p` or `-E`, and requires a serialized operand with
`-o`. A missing operand keeps tmux's native selection or previous-layout
behavior. Mirrored presets require tmux 3.5.

## %output is cut by byte count, not by character

Control mode's `control_write_callback` gives each pane with pending output a
byte share of an 8192-byte write buffer and cuts at that byte count, so a
multi-byte UTF-8 character can be split across two `%output` lines for the
same pane. A client must decode each pane's output as one continuous byte
stream — a character cut between two pushes belongs to the push that finishes
it, not the one that started it — rather than decoding each `%output` line on
its own.

## A pane command of one word goes to the default shell

tmux runs a pane command of two or more words with `execvp`, and hands a
command of one word to the default shell as `-c` text
([`spawn.c` at 3.3a](https://github.com/tmux/tmux/blob/3.3a/spawn.c#L425-L453),
unchanged at 3.8). An executable with no arguments is one word, so a path that
holds a space is split there and the pane exits 127. `Program` therefore
always starts `/usr/bin/env -u TOKEN -- EXECUTABLE ARGUMENT...`, which is never
one word and leaves the executable as the pane's process. When `execvp` itself
fails, tmux's child exits 1 with nothing on the screen; through `env` the pane
shows a message and exits 126 or 127.

A shell in that place changes what the program is given. `dash` imports only
variables whose names it allows, so `spring.profiles.active` is dropped, and it
sets `IFS`, `OPTIND` and `PPID` itself. `bash` can print warnings and traces of
its own first. `env` takes any word with `=` for a variable, so an executable
with one in its path still goes through `sh`, after `env`.

## A program's last output can be lost

When tmux reaps a pane's child, `server_child_exited` closes the pane's
terminal unless `window_pane_destroy_ready` finds bytes waiting to be read
([`server.c` at 3.8](https://github.com/tmux/tmux/blob/3.8/server.c#L490-L513),
[`window.c` at 3.8](https://github.com/tmux/tmux/blob/3.8/window.c#L494-L516)).
What the child wrote and tmux has not read by then is gone, and the check does
not catch all of it. On 3.8, a pane kept by `remain-on-exit` whose program ran
`seq 1 3000` and exited was dead, held its exit status and ended before line
3000 in 15 of 600 runs, at lines from 1 to 2906. A program that printed `done`
and exited showed nothing in 1 of 1000. A capture half a second later showed
the same rows each time it was tried, so the output was gone.

Before 3.7 the check is weaker: 3.3a through 3.6b look for waiting bytes only
when the pane is piped
([`window.c` at 3.6b](https://github.com/tmux/tmux/blob/3.6b/window.c#L369-L384)),
and 3.7 looks for every pane
([`window.c` at 3.7](https://github.com/tmux/tmux/blob/3.7/window.c#L371-L384),
[`CHANGES` at 3.7](https://github.com/tmux/tmux/blob/3.7/CHANGES?plain=1#L50)).
Unpiped, the program that printed `done` showed nothing in 1 to 11 of 150 runs
on each of 3.3a, 3.4, 3.5, 3.6 and 3.6b, and in none of 150 on 3.7, 3.7c and
3.8.

Below 3.7 `Program` therefore pipes the pane to `cat >/dev/null`, in the
command group that starts the program, which puts those releases level with
3.8: piped, `done` was missing in 1 of 1000 runs on 3.3a, and `seq 1 3000` was
cut short in 4 of 600 on 3.3a and 6 of 600 on 3.6. tmux keeps one pipe per
pane, so `Pane.pipeTo` on a program's pane takes the pipe's place and
`Pane.stopPiping` removes it. A pipe that a user's hook opened as the session
was made has the same effect, and `Program` opens none beside it.

A larger output shows what the pipe is worth. Through `Server.runProgram`,
`seq 1 5000; exit 7` ended before line 5000 in 5 of 900 runs on 3.3a, 17 on
3.6b, 12 on 3.7 and 6 on 3.8, and exited 7 every time. In a pane kept by
`remain-on-exit` with no pipe, the same command ended early in 23 of 60 runs on
3.3a, 57 of 60 on 3.6b and 1 of 60 on 3.7.

`Program` does not close the gap that is left, on any release. The program is
the pane's own process, which is what lets tmux report its exit status and its
signal exactly, so nothing of the library's runs between the program's last
write and its exit. Through `Server.runProgram`, a program that printed one
line and exited 7 was reported as exiting 7 in each of 120 runs on 3.3a and on
3.8, and its line was missing once on 3.3a. `ProgramScreen` says what can be
missing, and the tests of `Program` read a file the program wrote, or a screen
whose program stays until the test has seen its output there. The
counts are from one Linux x86-64 machine that was busy with other work, so
they show that the loss happens and not how often it does elsewhere.

## A new pane's PATH is the client's

When a command makes a pane, tmux puts the `PATH` of the client that ran the
command over the one from the session and from `-e`, unless that client is
attached
([`spawn.c` at 3.3a](https://github.com/tmux/tmux/blob/3.3a/spawn.c#L314-L325),
[`spawn.c` at 3.8](https://github.com/tmux/tmux/blob/3.8/spawn.c#L413-L424)).
It does the same with values of its own for `TERM`, `SHELL`, `TMUX` and
`TMUX_PANE`, among others. `Program` therefore gives each variable set with
`ProgramSpec.Builder.env` to the `env` that starts the program, too. Without
that a `PATH` does not arrive, and a program found only there ends with status
127.

## Rows can go from a pane without a trace

When a pane's history holds `history-limit` rows, tmux drops the oldest tenth
of the limit, at least one row, before it adds the next
([`grid.c` at 3.3a](https://github.com/tmux/tmux/blob/3.3a/grid.c#L348-L371),
[`grid.c` at 3.8](https://github.com/tmux/tmux/blob/3.8/grid.c#L448-L475)).
With `history-limit` 100, a program that printed 500 rows left 120 of them on
3.3a and on 3.8, with nothing in a capture to say so. 3.8 counts the dropped
rows in `history_collected`
([`format.c` at 3.8](https://github.com/tmux/tmux/blob/3.8/format.c#L1918-L1927));
earlier releases have no such format. The length of the history does not tell:
it becomes shorter when a taller window takes rows back, when a wider one joins
wrapped rows, and when the history is cleared with `clear-history` or
`ESC[3J`, which no release counts.

`Program` therefore leaves a mark. Before the program starts, the process that
holds the pane prints a blank cell in a colour of its own and scrolls it into
the history. `respawn-pane` clears what is shown and keeps the history
([`screen.c` at 3.3a](https://github.com/tmux/tmux/blob/3.3a/screen.c#L97-L121),
[`screen.c` at 3.8](https://github.com/tmux/tmux/blob/3.8/screen.c#L108-L141)),
and the oldest rows go first. While the mark is the pane's first row, nothing
above the program's rows is missing. `ProgramScreen.truncated` is true when it
is not, and always with a limit of 0, where tmux keeps no history.

A window that becomes lower loses the rows below the cursor, and nothing counts
those either
([`screen.c` at 3.3a](https://github.com/tmux/tmux/blob/3.3a/screen.c#L329-L344),
[`screen.c` at 3.8](https://github.com/tmux/tmux/blob/3.8/screen.c#L430-L444)).
With 20 rows on 80 by 24 and the cursor moved up 15, a window 10 high kept 10,
on 3.3a, 3.7c, 3.8 and 3.8b, and the others did not come back at 24 high. The
pane keeps no record of the heights it had. `ProgramScreen.truncated` is
therefore true once the height, `window_id`, `window_linked_sessions`,
`session_last_attached` or the window's own `window-size` is not what it was at
the start. `resize-window` sets that option to `manual`. `#{window-size}` does
not show it where the user's default is `manual` too, so it is read with
`show-options -w` without `-A`.

Some ways to another height and back leave none of these signs. The same rows
went, and `truncated` was false, on 3.3a, 3.7c and 3.8b after a split that was
closed again, a `swap-pane` with a shorter pane and back, and a client of a
second session that the window was linked into for a while. So it was after
`resize-window` and back with `window-size` unset again, after
`resize-pane -T`, and after `send-keys -R` with `scroll-on-clear` off.

## Terminal bytes, colours and invalid UTF-8

`Program.screen` captures without `-e`, so SGR colours and text attributes are
dropped. On 3.3a through 3.5a, tmux drops an invalid UTF-8 byte written to a
pane (`bad:end` for `bad:\377end`). From 3.6 onward, `input_stop_utf8` writes
`U+FFFD` (`\357\277\275`) instead
([`input.c` at 3.6](https://github.com/tmux/tmux/blob/3.6/input.c#L777-L789),
[`input.c` at 3.8](https://github.com/tmux/tmux/blob/3.8/input.c#L781-L793)).
The transport escapes any remaining malformed byte on tmux stdout as `\xNN`.

Arguments and environment values passed to `ProgramSpec` can appear in tmux's
message log (`tmux show-messages`) after the pane is gone.

On tmux 3.5 through 3.7c, stopping any tmux client while a user's printing or
failing `run-shell` hook runs can end the tmux server; this applies to every
command, not only to one hook. The library never stops a client on an internal
timeout, so only a caller-supplied deadline, cancellation, or process exit can
trigger this.

A program that switches to the alternate screen hides the rows that were on
the normal one. tmux puts them aside
([`screen.c` at 3.3a](https://github.com/tmux/tmux/blob/3.3a/screen.c#L580-L600),
[`screen.c` at 3.8](https://github.com/tmux/tmux/blob/3.8/screen.c#L692-L718)),
and a capture returns the history and what is shown. After 60 rows and the
switch, on 80 by 24, it had rows 1 to 37 and not the other 23, on 3.3a and on
3.8. `ProgramScreen.truncated` is therefore true while `alternate_on` is.

## A dead pane's exit status arrives separately, and can be lost

`pane_dead` turns `1` when the pane's terminal closes, and `pane_dead_status`
and `pane_dead_signal` are filled in when tmux reaps the child
([`format.c` at 3.3a](https://github.com/tmux/tmux/blob/3.3a/format.c#L1761-L1802)).
The two come from different events, so a read can find the pane dead with both
fields empty. `Program.awaitExit` keeps reading for 500 ms after the pane dies
before it reports `STATUS_MISSING`.

The status can be there first as well. tmux does not close the terminal of a
program that has ended while bytes wait in it
([`window.c` at 3.3a](https://github.com/tmux/tmux/blob/3.3a/window.c#L370-L385),
[`window.c` at 3.8](https://github.com/tmux/tmux/blob/3.8/window.c#L494-L516)),
and looks again only when the terminal closes, which a child of the program can
hold off for as long as it runs. On 3.8 a program that exited 7 and left a child
writing could then read as `pane_dead` 0 with `pane_dead_status` 7.
`Program.awaitExit` reports that status, after the same 500 ms, in which tmux
reads what the program wrote.

The same function holds the terminal open while the command that the pane is
piped to has not been given everything, and removing the pane drops the rest.
With a user's `pipe-pane 'sleep 3; exec cat >> LOG'`, a program that printed
100,000 rows and exited 7 left about 8,000 of them in the log when its pane was
removed after those 500 ms, on 3.3a, 3.6b, 3.7c and 3.8b. While `pane_pipe` is
1, `Program.awaitExit` therefore goes on until the pane is dead or the deadline
has passed, and the log then had every row. Before 3.7 `pane_pipe` is 1 for the
library's own pipe as well, which holds nothing up: with a child that wrote
without a pause, 225 waits on 3.3a, 3.5 and 3.6b took 720 ms at most.

On a tmux built with utempter, as Ubuntu 24.04's 3.4 package is, 3.3a through
3.5 can miss the child's `SIGCHLD` while `utempter_remove_record` runs
([`server-fn.c` at 3.5](https://github.com/tmux/tmux/blob/3.5/server-fn.c#L318-L330)).
The status then stays empty until another child of the server exits, because
one `SIGCHLD` has tmux collect every child that has exited
([`server.c` at 3.5](https://github.com/tmux/tmux/blob/3.5/server.c#L461-L480)).
3.6 sends itself the signal again afterwards
([`server-fn.c` at 3.6](https://github.com/tmux/tmux/blob/3.6/server-fn.c#L320-L333)).
On a 3.4 built with Ubuntu's libutempter, 6 of 150 programs that ran `exit 7`
had no status two seconds after the pane died, and each had it after one
`run-shell -b true`.

`Program.awaitExit` therefore has a tmux before 3.6 run one job,
`run-shell -b -t PANE '/bin/sh -c :'`, the first time a wait finds the pane
dead with no status. It is sent once for a program, however many waits follow:
tmux marks the pane dead after `utempter_remove_record` has returned, so a
child that exits later is seen in the ordinary way. Through `Server.runProgram`
on that build, 3 of 150 programs ended as `STATUS_MISSING` without the job and
none of 300 with it. The registry records the repair as `program-exit-missed`,
and the pipe below 3.7 as `program-output-unread-at-exit`.

A test can count those jobs on 3.5 only. That release runs a job through the
session's `default-shell`
([`job.c` at 3.5](https://github.com/tmux/tmux/blob/3.5/job.c#L94-L99)), where
3.3a and 3.4 run `/bin/sh`
([`job.c` at 3.3a](https://github.com/tmux/tmux/blob/3.3a/job.c#L153)), as
3.5a and later do again for `run-shell`
([`job.c` at 3.5a](https://github.com/tmux/tmux/blob/3.5a/job.c#L96-L106)).
With `default-shell` set to a script that appends a line and runs `/bin/sh`,
three `run-shell -b` jobs left three lines on 3.5 and none on 3.3a, 3.4, 3.5a,
3.6, 3.6b, 3.7 and 3.8.

`pane_dead_signal` is the signal's number where the platform has no
`sys_signame`, as on Linux, and its name where it has
([`tmux.c` at 3.3a](https://github.com/tmux/tmux/blob/3.3a/tmux.c#L266-L277)).
`ProgramExit.Signalled.number()` reads either.

`pane_pid` still names the process of a dead pane up to 3.7c
([`format.c` at 3.7c](https://github.com/tmux/tmux/blob/3.7c/format.c#L2283-L2290)),
and is empty for one on 3.8
([`format.c` at 3.8](https://github.com/tmux/tmux/blob/3.8/format.c#L2578-L2585)).
On 3.8 a dead pane alone does not say whose process ended: after
`respawn-pane -k` with `sh -c 'exit 9'` in a program's pane, the pane reads
dead with status 9 and no `pane_pid`, the same as a program that exited 9.

3.8 prints `pane_pid` only while the pane's terminal is open, and calls a pane
dead only once the terminal has closed and the exit status is recorded
([`format.c` at 3.8](https://github.com/tmux/tmux/blob/3.8/format.c#L2255-L2267)).
A program that closed its terminal, ignored `SIGHUP` and kept running read as
`pane_dead` 0 with no `pane_pid` on 3.8, where 3.7 and 3.7c still named its
process and 3.3a and 3.6 called the pane dead with no status.

## Telling a respawned pane from the program's

A pane keeps the command it was last started with, `pane_start_command`, after
that command has ended, on every release. `Program` starts its program, and the
process that holds the pane before it, through `/usr/bin/env -u TOKEN --`,
where TOKEN is random, belongs to one start and is no variable's name. A pane is
the program's while its command begins with those words, `pane_tty` is the
program's terminal and `pane_pid` is its process or empty. They are read in one
answer with the exit status.

TOKEN is not the session's name, which a user's hook on `after-new-session` can
write into the command of a pane it opens. Nor is it enough that a command
holds it. tmux puts quotes around a word with a space in it, and a command line
given as one word has one
([`arguments.c` at 3.3a](https://github.com/tmux/tmux/blob/3.3a/arguments.c#L525-L569)),
so only a pane started from those same words begins with them.

A respawn that names no command runs the same one again. `pane_pid` tells the
two apart through 3.7c, and on 3.8 while the second one runs. From 3.8
`respawn-pane -k -E` empties the pane and keeps its command too. On 3.8b such a
pane never reads as dead, and its `pane_tty` is empty, which it is in no other
state. On 3.8 `pane_tty` keeps its value. 3.8 is also the first release whose
panes have a `pane-created` hook, and it runs for both respawns
([`options-table.c` at 3.8](https://github.com/tmux/tmux/blob/3.8/options-table.c#L2006-L2007),
[`spawn.c` at 3.8](https://github.com/tmux/tmux/blob/3.8/spawn.c#L104-L110),
[`spawn.c` at 3.8](https://github.com/tmux/tmux/blob/3.8/spawn.c#L592)).
`Program` sets that hook on its pane, where it takes the place of a user's
global one, to set the option `@libtmux-program-respawned`.

tmux looks a hook up when the event happens and puts its commands in a queue
([`hooks.c` at 3.8](https://github.com/tmux/tmux/blob/3.8/hooks.c#L60-L78),
[`hooks.c` at 3.8](https://github.com/tmux/tmux/blob/3.8/hooks.c#L104-L146)),
which a `run-shell` in any user's event hook holds until the job ends. With
`window-linked` set to `run-shell 'sleep 0.5'`, a hook set before the program
started ran after the program had ended in 30 of 30 runs on 3.8. `Program`
therefore sets its hook after the program has started, so it cannot run for
the program itself, and only a respawn that names no command depends on it, and
on 3.8 one that empties the pane.

The hook does not tell of every respawn. It is late while the queue is held,
and something can unset it. It never runs for a respawn that is itself a command
of an event hook, because tmux runs no hook for what a hook does
([`hooks.c` at 3.8](https://github.com/tmux/tmux/blob/3.8/hooks.c#L246-L248)).
A user's `pane-died` hook that says `respawn-pane` is such a one.

What is left is the terminal's name. The system gives out the lowest number that
is free. The program got its terminal while the process that held the pane still
had a lower one, so a later run of the same command gets the lower one if it is
free by then. With `pane-died` set to
`if-shell -F '#{==:#{pane_dead_status},0}' respawn-pane`, a program that exits 0
the first time and 42 the second was told from its second run in 16 of 40 runs
on 3.8 and 3.8b on a busy system, and in 0 of 20 without the name. With
`respawn-pane -k` in a `window-renamed` hook it was told in 78 of 80, and
always while the first run held its terminal open. Nothing else in the pane
counts its processes, so a second run that has ended on a terminal of the same
name passes for the program, unless a look told of it while it ran: `Program`
remembers that. A waiting client would see each one
([#385](https://github.com/libtmux/libtmux-java/issues/385)). A pane that a hook
emptied on 3.8 reports the hangup that the respawn sent the program, and its
rows can be another's.

`display-message -p -t` on a pane that no longer exists does not fail on 3.3a,
3.4 or 3.8: it expands the format against nothing and prints empty fields. A
read of a program's state therefore asks for `pane_id` as well and compares it.

## Removing a session is not removing what was started in it

Any client can add a window or a pane to a session, swap a pane into it, link
its windows elsewhere or move its panes out. On 3.3a, 3.7 and 3.8,
`kill-session` on a session made for one process ended another client's window
there, and its pane beside the process. With a pane swapped in from elsewhere
it ended that pane and left the process running, and with the window linked to
a second session, or the pane joined to another window, the process ran on too.

`kill-pane` with the pane's id ended the process in each of those cases and
left the other panes running. tmux removes the window with its last pane, and
each session with its last window
([`server-fn.c` at 3.3a](https://github.com/tmux/tmux/blob/3.3a/server-fn.c#L178-L218),
[`server-fn.c` at 3.8](https://github.com/tmux/tmux/blob/3.8/server-fn.c#L220-L263)).
`Program.close` therefore removes the program's pane by its id, in an
`if-shell` that tests whether the pane still holds the program's process.
Another client's `respawn-pane -k` keeps the pane and its id and starts
something else there, and from 3.8 `respawn-pane -k -E` leaves it with no
process at all. The hook runs for that one too and records an empty process
([`spawn.c` at 3.8](https://github.com/tmux/tmux/blob/3.8/spawn.c#L458-L464),
[`spawn.c` at 3.8](https://github.com/tmux/tmux/blob/3.8/spawn.c#L592)).

A start that fails or is interrupted may not have been told that id. Until the
program replaces it, the pane runs a placeholder whose command holds a random
word of that start, so the cleanup removes the pane whose `pane_start_command`
is that command. A user's hook that opens a pane with `#{pane_start_command}`
copies it. With two such panes the cleanup cannot tell which is the program's.
It then removes neither, and names both.

The session's name does not lead to that pane either. A hook such as
`set-hook -g after-new-session 'split-window -h'` runs before the next command
of the same group, and the session's active pane is then the hook's. On 3.3a
and 3.8 a start that went on to address the pane as `=NAME:` ran the program in
the hook's pane, over what the hook had started there, and left the
placeholder running. `Program` reads the pane's id from `new-session` first and
sends the rest to that id. A pane a hook opened stays after the close and
keeps the session.

## A slow reply is cut short and still succeeds

From 3.7 tmux stops expanding a format after 100 ms, writes only to its log,
and the command exits 0 with what it had
([`format.c` at 3.7](https://github.com/tmux/tmux/blob/3.7/format.c#L4194-L4206),
[`format.c` at 3.8](https://github.com/tmux/tmux/blob/3.8/format.c#L4748-L4764)).
The lines `Program` reads about its pane therefore end in a mark: a wait looks
again when it is missing, and a start or a read of the screen fails. A start
that fails removes its pane. A listing of the server's panes has no such mark,
but a row that was cut has too few fields or too many, and a start takes the
listing again.

A condition of `if-shell -F` that is cut short is most often false, and the
command exits 0 with the other branch. With a 3.8 server stopped for 120 ms at a
time, 1 of 60 runs reported its program's status and left the pane there.
`Program` has the other branch print a line, and then asks whose the pane is.
The guard every command of a captured server runs behind is such a condition
too, and reads as another server when it is cut. Nothing has run then, so
`Program` sends the step up to four times more before it believes that.

It can also be true. Once the time is up each side of a comparison is empty,
and the two are equal
([`format.c` at 3.8](https://github.com/tmux/tmux/blob/3.8/format.c#L4867-L4889),
[`format.c` at 3.8](https://github.com/tmux/tmux/blob/3.8/format.c#L6717-L6718)).
With a clock that leapt by 110 ms in 1 of 30 readings, `#{==:#{pane_pid},1}` was
1 in 215 of 2000 readings on 3.7 and in 114 of 2000 on 3.8b.
`#{?#{==:#{pane_pid},1},1,0}` never was, because the 1 is then left out as
well, so `Program` writes its conditions that way.

## A command whose target pane is gone can read another pane

`display-message`, `if-shell` and `run-shell` accept a `-t` pane that no longer
exists
([`cmd-display-message.c` at 3.8](https://github.com/tmux/tmux/blob/3.8/cmd-display-message.c#L46),
[`cmd-if-shell.c` at 3.8](https://github.com/tmux/tmux/blob/3.8/cmd-if-shell.c#L49),
[`cmd-run-shell.c` at 3.8](https://github.com/tmux/tmux/blob/3.8/cmd-run-shell.c#L51)).
`if-shell` and `run-shell` then fill in the session, window and pane their
formats read from a client: its session, that session's current window and
that window's active pane
([`format.c` at 3.3a](https://github.com/tmux/tmux/blob/3.3a/format.c#L4888-L4893),
[`format.c` at 3.8](https://github.com/tmux/tmux/blob/3.8/format.c#L7015-L7020)).
With a client attached, `#{pane_pid}` in an `if-shell -F -t` aimed at a gone
pane is therefore the process of the pane that client shows.
`display-message -p -t` on a gone pane reads no session
([`cmd-display-message.c` at 3.8](https://github.com/tmux/tmux/blob/3.8/cmd-display-message.c#L122-L127))
and prints every field empty, and `capture-pane`, `kill-pane` and
`kill-session` fail.

`Program.terminate` therefore tests `#{pane_id}` against the program's pane
before it tests the process, and sends the signal to the process number it
recorded at the start, never to `#{pane_pid}`. A read of the program's end
compares `#{pane_id}` too, so empty fields mean a pane that is gone.

The job that sends the signal first reads the process's parent, which has to be
the tmux server. On 3.8 a respawn whose `fork` failed, or `respawn-pane -k -E`
after the program ended, leaves a pane that is not dead and names no process,
as a program without a terminal does
([`spawn.c` at 3.8](https://github.com/tmux/tmux/blob/3.8/spawn.c#L348-L349)),
and the program's number may be another process's by then.
