"""Build from the staged package prepared by check.sh."""
import platform
import sys
import sysconfig
from pathlib import Path

from setuptools import find_packages, setup
from setuptools.command.bdist_wheel import bdist_wheel


class PlatformWheel(bdist_wheel):
    def finalize_options(self):
        super().finalize_options()
        self.root_is_pure = False

    def get_tag(self):
        # The library uses the C ABI, with no CPython extension entry point.
        if sys.platform == "darwin":
            major = platform.mac_ver()[0].split(".")[0]
            target = f"macosx_{major}_0_{platform.machine()}"
        elif sys.platform == "linux":
            target = sysconfig.get_platform().replace("-", "_")
        else:
            raise RuntimeError("The native SDK requires macOS or Linux")
        return "py3", "none", target


if not (Path("relang") / "semantics.txt").is_file():
    raise RuntimeError("Use ./gradlew pythonWheel to stage the matching library first")

setup(
    name="relang",
    version="0.1.0.dev0",
    description="Python bindings for the ReLang step engine and durable runner",
    packages=find_packages(),
    package_data={"relang": ["librelang.dylib", "librelang.so", "semantics.txt"]},
    python_requires=">=3.9",
    install_requires=["protobuf>=6.33.5,<7"],
    cmdclass={"bdist_wheel": PlatformWheel},
)
