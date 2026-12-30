"""Thread-confined ctypes bindings for librelang's step and managed APIs."""

import ctypes as C
import json
import os
from pathlib import Path
import re
import sys
import threading

from .outcomes import IntegerProfile


class NativeError(RuntimeError):
    def __init__(self, code: int, message: str):
        super().__init__(message)
        self.code = code


class LibraryError(NativeError):
    def __init__(self, message: str):
        super().__init__(-3, message)


class ClosedError(NativeError):
    def __init__(self, message: str):
        super().__init__(-1, message)


_PACKAGE = Path(__file__).resolve().parent
_LIMIT = 16 * 1024 * 1024
_TRANSPORT_LIMIT = (1 << 31) - 1
_PTR, _HANDLE, _INT = C.c_void_p, C.c_longlong, C.c_int
_INPUT = (C.c_char_p, _INT)
_OUTPUT = (_PTR, _INT)


def _library(path):
    if path is None:
        path = _PACKAGE / ("librelang.dylib" if sys.platform == "darwin" else "librelang.so")
    try:
        lib = C.CDLL(str(Path(path).resolve()))
    except (OSError, ValueError) as exc:
        raise LibraryError(f"Cannot load librelang from {path}: {exc}") from exc

    def bind(name, result, *args):
        try:
            function = getattr(lib, name)
        except AttributeError as exc:
            raise LibraryError(f"Incompatible librelang at {path}: missing {name}") from exc
        function.argtypes = args
        function.restype = result

    # Resolve every capability before creating an isolate or opening a store.
    bind("graal_create_isolate", _INT, _PTR, _PTR, C.POINTER(_PTR))
    bind("graal_tear_down_isolate", _INT, _PTR)
    bind("relang_abi_version", _INT, _PTR)
    bind("relang_runtime_version", _INT, _PTR, *_OUTPUT)
    bind("relang_runtime_semantics", _INT, _PTR, *_OUTPUT)
    bind("relang_last_error", _INT, _PTR, *_OUTPUT)
    bind("relang_load", _HANDLE, _PTR, *_INPUT)
    bind("relang_unload", _INT, _PTR, _HANDLE)
    bind("relang_step", _INT, _PTR, _HANDLE, *_INPUT, *_OUTPUT)
    bind("relang_step_result", _INT, _PTR, _HANDLE, *_OUTPUT)
    bind("relang_validate", _INT, _PTR, _HANDLE, *_INPUT)
    bind("relang_runner_abi_version", _INT, _PTR)
    bind("relang_runner_open", _HANDLE, _PTR, *_INPUT)
    bind("relang_runner_call", _INT, _PTR, _HANDLE, *_INPUT)
    bind("relang_runner_result", _INT, _PTR, _HANDLE, *_OUTPUT)
    bind("relang_runner_close", _INT, _PTR, _HANDLE)
    bind("relang_runner_last_error", _INT, _PTR, *_OUTPUT)
    return lib


def _handle(value: int) -> int:
    # ctypes otherwise wraps oversized integers to potentially valid handles.
    if type(value) is not int or not 0 < value < 1 << 63:
        raise NativeError(-1, "Invalid native handle")
    return value


def _input(data: bytes, limit: int, code: int):
    # A bytes subclass can override __len__. Pass the actual allocation length to C.
    if type(data) is not bytes:
        raise TypeError("Expected bytes")
    if len(data) > limit:
        raise NativeError(code, f"Native input exceeds {limit} bytes")
    return data, len(data)


def _json(request: dict):
    if not isinstance(request, dict):
        raise NativeError(-2, "Expected a JSON object")
    try:
        data = json.dumps(request, ensure_ascii=False, allow_nan=False, separators=(",", ":")).encode()
    except (TypeError, ValueError, RecursionError) as exc:
        raise NativeError(-2, "Invalid runner request") from exc
    return _input(data, _LIMIT, -2)


def _read(function, *args) -> bytes:
    """Read an immutable result or diagnostic, never replay a managed operation."""
    size = function(*args, None, 0)
    if size < 0:
        raise NativeError(size, f"Cannot read {function.__name__}")
    if not size:
        return b""
    output = C.create_string_buffer(size)
    if function(*args, output, size) != size:
        raise LibraryError(f"Inconsistent byte count from {function.__name__}")
    return output.raw


class Native:
    """One isolate. Create, use and close on the same thread in the same process."""

    def __init__(self, library=None):
        self._lib = lib = _library(library)
        try:
            expected = (_PACKAGE / "semantics.txt").read_text(encoding="ascii").strip()
        except (OSError, UnicodeError) as exc:
            raise LibraryError(f"Cannot read packaged semantics.txt: {exc}") from exc
        if not re.fullmatch(r"[a-f0-9]{64}", expected):
            raise LibraryError("Invalid packaged semantics.txt")
        self._owner = threading.current_thread()
        self._pid = os.getpid()
        thread = _PTR()
        code = lib.graal_create_isolate(None, None, C.byref(thread))
        if code or not thread:
            raise LibraryError(f"Cannot create GraalVM isolate (code {code})")
        self._thread = thread
        try:
            step = lib.relang_abi_version(thread)
            runner = lib.relang_runner_abi_version(thread)
            if step != 3 or runner != 3:
                raise LibraryError(f"Expected ABI 3, got step ABI {step} and runner ABI {runner}")
            version = _read(lib.relang_runtime_version, thread)
            if not re.fullmatch(rb"0\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)", version):
                raise LibraryError(f"Invalid librelang runtime version {version!r}")
            self.version = version.decode("ascii")
            actual = _read(lib.relang_runtime_semantics, thread)
            if actual != expected.encode("ascii"):
                raise LibraryError(f"Incompatible librelang semantics: expected {expected}, got {actual!r}")
            self.semantics = expected
        except BaseException:
            self.close()
            raise

    @property
    def closed(self) -> bool:
        return self._thread is None

    def _check(self):
        if self.closed:
            raise ClosedError("Native isolate is closed")
        if os.getpid() != self._pid or threading.current_thread() is not self._owner:
            raise ClosedError("Use the native isolate on its owner thread and process")

    def __enter__(self):
        self._check()
        return self

    def __exit__(self, *exc):
        self.close()

    def close(self):
        if self.closed:
            return
        self._check()
        thread, self._thread = self._thread, None
        code = self._lib.graal_tear_down_isolate(thread)
        if code:
            raise LibraryError(f"Cannot tear down GraalVM isolate (code {code})")

    def _checked(self, code, managed=False):
        if code < 0:
            error = self._lib.relang_runner_last_error if managed else self._lib.relang_last_error
            message = _read(error, self._thread).decode("utf-8", errors="replace")
            raise NativeError(code, message or f"Native operation failed (code {code})")
        return code

    def load(self, data: bytes) -> int:
        self._check()
        return self._checked(self._lib.relang_load(self._thread, *_input(data, _LIMIT, -1)))

    def unload(self, handle: int):
        self._check()
        # The step ABI does not set a diagnostic on unload.
        if self._lib.relang_unload(self._thread, _handle(handle)):
            raise NativeError(-1, "Unknown module handle")

    def validate(self, handle: int, data: bytes):
        self._check()
        self._checked(self._lib.relang_validate(self._thread, _handle(handle), *_input(data, _TRANSPORT_LIMIT, -8)))

    def step(self, handle: int, data: bytes) -> bytes:
        self._check()
        args = self._thread, _handle(handle), *_input(data, _TRANSPORT_LIMIT, -8)
        output = C.create_string_buffer(65536)
        size = self._checked(self._lib.relang_step(*args, output, len(output)))
        if size > len(output):
            # Retrieve the buffered response without evaluating the event twice.
            output = C.create_string_buffer(size)
            if self._checked(self._lib.relang_step_result(self._thread, handle, output, size)) != size:
                raise LibraryError("Inconsistent step response length")
        return output[:size]

    def runner_open(self, config: dict) -> int:
        self._check()
        if not isinstance(config, dict):
            raise NativeError(-2, "Expected a runner configuration object")
        options = dict(config)
        options.setdefault("abi", 3)
        options.setdefault("integerProfile", IntegerProfile()._json())
        options.setdefault("semantics", self.semantics)
        return self._checked(self._lib.relang_runner_open(self._thread, *_json(options)), managed=True)

    def runner_call(self, handle: int, request: dict) -> dict:
        self._check()
        args = self._thread, _handle(handle)
        self._checked(self._lib.relang_runner_call(*args, *_json(request)), managed=True)
        data = _read(self._lib.relang_runner_result, *args)
        try:
            result = json.loads(data.decode("utf-8"))
        except (ValueError, RecursionError) as exc:
            raise LibraryError("Invalid runner response. Check status before retrying.") from exc
        if not isinstance(result, dict):
            raise LibraryError("Expected a runner response object. Check status before retrying.")
        return result

    def runner_close(self, handle: int):
        self._check()
        self._checked(self._lib.relang_runner_close(self._thread, _handle(handle)), managed=True)
