"""A workspace builder that records its pid and then sleeps, so a test can cancel the load.

ExecutionTest loads a workspace that names `cancel_extension:Builder` with `marker` set
to a path. After the topology is built the builder prints `bridge-ready`, writes its pid
to the marker and sleeps; the test interrupts the load and checks the process is gone.
"""

import os
import time
from pathlib import Path

from libtmux.session import Session
from tmuxp.workspace.builder.classic import ClassicWorkspaceBuilder


class Builder(ClassicWorkspaceBuilder):
    def build(self, session: Session | None = None, append: bool = False) -> None:
        super().build(session=session, append=append)
        print("bridge-ready\x1b", flush=True)
        Path(self.session_config["marker"]).write_text(str(os.getpid()))
        time.sleep(30)
