"""The server reacts to free disk space, so tests must not depend on the machine: the Codex sandbox has a 256 MB /tmp."""
import os

import pytest


@pytest.fixture(autouse=True)
def disk(monkeypatch):
    """Every test sees a 100 GB disk with `disk["free"]` bytes free (50 GB unless the test changes it)."""
    state = {"free": 50 * 2**30}

    def statvfs(_path):
        block = 4096
        free = state["free"] // block
        return os.statvfs_result((block, block, 100 * 2**30 // block, free, free, 0, 0, 0, 0, 255))

    monkeypatch.setattr(os, "statvfs", statvfs)
    return state
