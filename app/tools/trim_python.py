"""Repackage the pinned Android wrapper without development-only runtime files."""

from io import BytesIO
from pathlib import Path
import sys
from zipfile import ZipFile


# QuickJS runs from libqjs.so. The static library is only for linking binaries.
EXCLUDE = {"usr/lib/quickjs/libquickjs.a"} | {
    f"usr/lib/python3.12/lib-dynload/{name}.cpython-312.so"
    for name in (
        "_ctypes_test",
        "_testbuffer",
        "_testcapi",
        "_testclinic",
        "_testimportmultiple",
        "_testinternalcapi",
        "_testmultiphase",
        "_testsinglephase",
        "_xxtestfuzz",
        "xxlimited",
        "xxlimited_35",
    )
}


def trim(data):
    output = BytesIO()
    with ZipFile(BytesIO(data)) as source, ZipFile(output, "w") as target:
        missing = EXCLUDE.difference(source.namelist())
        if missing:
            raise ValueError(f"Review exclusions for changed Python bundle: {missing}")
        for entry in source.infolist():
            if entry.filename not in EXCLUDE:
                # Preserve Unix symlink attributes and targets for shared libraries.
                target.writestr(entry, source.read(entry))
    return output.getvalue()


def repackage(wrapper, destination):
    destination.parent.mkdir(parents=True, exist_ok=True)
    with ZipFile(wrapper) as source, ZipFile(destination, "w") as target:
        for entry in source.infolist():
            data = source.read(entry)
            if entry.filename.endswith("/libpython.zip.so"):
                data = trim(data)
            target.writestr(entry, data)


if __name__ == "__main__":
    repackage(Path(sys.argv[1]), Path(sys.argv[2]))
