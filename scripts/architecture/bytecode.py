"""Inspect actual class dependencies with the JDK tool, not a custom class-file parser."""
import os
from pathlib import Path
import re
import shutil
import subprocess
import zipfile


def jdk_tool(name):
    home = os.environ.get("JAVA_HOME")
    candidate = Path(home) / "bin" / name if home else None
    if candidate and candidate.is_file():
        return str(candidate)
    found = shutil.which(name)
    if not found:
        raise ValueError(f"{name} not found; configure a JDK 17 JAVA_HOME")
    return found


def project_class_headers(path, namespace):
    path = Path(path)
    prefix = namespace.replace(".", "/") + "/"
    if path.is_dir():
        for entry in (path / prefix).rglob("*.class"):
            with entry.open("rb") as stream:
                yield entry.relative_to(path).as_posix(), stream.read(8)
    elif path.suffix == ".jar" and path.is_file():
        with zipfile.ZipFile(path) as archive:
            for entry in archive.namelist():
                if entry.startswith(prefix) and entry.endswith(".class"):
                    with archive.open(entry) as stream:
                        yield entry, stream.read(8)
    else:
        raise ValueError(f"Expected project class directory or jar, got: {path}")


def check_bytecode(paths, policy):
    project, groups = set(), set()
    errors, version_errors, references = [], [], []
    for path in paths:
        for entry, header in project_class_headers(path, policy.namespace):
            name = entry[:-6].replace("/", ".")
            project.add(name)
            relative = policy.relative(name)
            if policy.is_generated(relative):
                continue
            if len(header) != 8 or header[:4] != b"\xca\xfe\xba\xbe":
                version_errors.append(f"bytecode {name}: invalid class-file header")
            elif (major_version := int.from_bytes(header[6:8], "big")) != 61:
                version_errors.append(f"bytecode {name}: expected JVM 17 class-file version 61, found {major_version}")
            group = policy.owner(relative)
            if group is None:
                errors.append(f"bytecode {name}: unregistered source class")
            else:
                groups.add(group)
    if not project:
        raise ValueError("No project classes found; refusing to pass an empty bytecode check")
    if version_errors:
        return errors + version_errors, references, groups
    command = [jdk_tool("jdeps"), "-verbose:class", "-filter:none", "--ignore-missing-deps", *map(str, paths)]
    result = subprocess.run(command, text=True, capture_output=True, check=True)
    edges = 0
    for line in result.stdout.splitlines():
        match = re.match(r"\s*(\S+)\s+->\s+(\S+)\s+", line)
        if not match or match[1] not in project:
            continue
        edges += 1
        source, target = match.groups()
        relative = policy.relative(source)
        if policy.is_generated(relative):
            continue
        group = policy.owner(relative)
        if not group:
            continue
        references.append((group, target, f"bytecode {source}"))
        target_relative = policy.relative(target)
        if target_relative is not None and not policy.is_generated(target_relative) and target not in project:
            errors.append(f"bytecode {source}: missing project dependency {target}")
    if not edges:
        raise ValueError("jdeps produced no class dependency records")
    return errors, references, groups
