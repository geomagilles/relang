"""Run a new two-request workflow in a temporary journal."""
import asyncio
from pathlib import Path
from tempfile import TemporaryDirectory

from relang.runner import Runner

SOURCE = """
let a = request("echo", 7, 1, 1h);
let b = request("echo", 5, 1, 1h);
let first: Int = await a;
let second: Int = await b;
first * 100 + second;
"""


async def echo(request):
    await asyncio.sleep(0)
    return request.argument


async def run(path):
    async with Runner(SOURCE, path, "echo-v1", actions={"echo": echo}) as runner:
        state = await runner.start()
        while state.requests:
            state = await runner.deliver(state, state.requests[-1])
        return state.result


if __name__ == "__main__":
    with TemporaryDirectory() as directory:
        result = asyncio.run(run(Path(directory) / "execution"))
        assert result == 705
        print(result)
