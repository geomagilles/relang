"""Run the compiled queued example in a host that supplies echo replies."""
import sys
import time
import uuid
from collections import deque
from pathlib import Path

from relang.core import Module


def now():
    return time.time_ns() // 1_000_000


def run(bytecode):
    with Module(bytecode) as program:
        step = program.start(str(uuid.uuid4()), now_millis=now())
        pending = deque(step.commands)
        while pending:
            command = pending.popleft()
            if command.action != "echo":
                raise ValueError(f"Unknown action {command.action}")
            step = program.complete(step.state, command.operation_id, command.argument,
                                    now_millis=now())
            pending.extend(step.commands)
        if step.position != "result":
            raise RuntimeError(f"Unexpected position {step.position}")
        return step.result


if __name__ == "__main__":
    result = run(Path(sys.argv[1]).read_bytes())
    assert result == 705
    print(result)
