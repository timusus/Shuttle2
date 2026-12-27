#!/usr/bin/env python3
"""Warns when a commonMain signature gains a parameter and Swift callers under ios/ are not in the change.

    swift-callers.py <base> [<head>]    head defaults to the working tree

Kotlin default arguments don't reach Swift, so a defaulted parameter counts too. Advisory: prints one
line per declaration and always exits 0 on a completed check.
"""
import re
import subprocess
import sys
from pathlib import Path

KOTLIN = re.compile(r"(^|/)src/commonMain/.*\.kt$")
NOISE = re.compile(r'"""[\s\S]*?"""|"(?:\\.|[^"\\\n])*"|\'(?:\\.|[^\'\\\n])+\'|//[^\n]*|/\*[\s\S]*?\*/')
MODIFIERS = (
    r"(?:(?:public|private|internal|protected|expect|actual|data|sealed|abstract|open|final|enum|value|inner|"
    r"annotation|companion|override|suspend|inline|operator|infix|tailrec|external|fun(?=\s+interface))\s+)*"
)
EVENT = re.compile(
    r"(?P<brace>[{}])"
    r"|(?P<mods>" + MODIFIERS + r")(?<![\w.:])(?:"
    r"(?P<type>class|interface|object)\b(?:[ \t]+(?P<tname>\w+))?"
    r"|fun\b\s*(?:<(?:[^<>]|<(?:[^<>]|<[^<>]*>)*>)*>\s*)?(?P<fname>[\w.<>?, *]+?)\s*(?=\())"
)
CONSTRUCTOR = re.compile(
    r"\s*(?:<(?:[^<>]|<[^<>]*>)*>)?\s*"
    r"(?P<mods>(?:(?:@[\w.]+(?:\([^)]*\))?|public|private|internal|protected)\s+)*)(?:constructor\s*)?\("
)
ANNOTATION = re.compile(r"@[\w.:]+(?:\((?:[^()]|\([^()]*\))*\))?")
HIDDEN = re.compile(r"\b(private|internal|protected)\b")


def git(*args):
    return subprocess.run(["git", "-c", "core.quotePath=false", *args], capture_output=True, text=True, check=True).stdout


def parameters(src, open_paren):
    """The parameter names of the list opening at open_paren, and the index after it."""
    depth, angle, parts, start = 0, 0, [], open_paren + 1
    i = open_paren
    while i < len(src):
        c = src[i]
        if c in "([{":
            depth += 1
        elif c in ")]}":
            depth -= 1
            if depth == 0:
                break
        elif c == "<" and src[i + 1 : i + 2] not in (" ", "="):
            angle += 1
        elif c == ">" and src[i - 1] not in "- ":
            angle = max(angle - 1, 0)
        elif c == "," and depth == 1 and angle == 0:
            parts.append(src[start:i])
            start = i + 1
        i += 1
    parts.append(src[start:i])
    names = []
    for part in parts:
        match = re.search(r"(\w+)\s*:", ANNOTATION.sub(" ", part))
        if match:
            names.append(match.group(1))
    return tuple(names), i + 1


def declarations(source):
    """{(kind, enclosing types, name): [parameter names, ...]} for what Swift can see."""
    src = NOISE.sub(lambda m: '""' if m.group()[0] in "\"'" else " ", source)
    found, stack, pending, pos = {}, [], None, 0
    while match := EVENT.search(src, pos):
        pos = match.end()
        if match["brace"] == "{":
            stack.append(pending)
            pending = None
            continue
        if match["brace"] == "}":
            if stack:
                stack.pop()
            continue
        # A None scope is a function body or lambda, whose declarations are local.
        local = any(scope is None for scope in stack)
        hidden = bool(HIDDEN.search(match["mods"])) or any(scope and scope[1] for scope in stack)
        outer = tuple(scope[0] for scope in stack if scope)
        if match["type"]:
            name = match["tname"] or "Companion"
            pending = (name, hidden)
            constructor = CONSTRUCTOR.match(src, pos) if match["type"] == "class" else None
            if constructor:
                names, pos = parameters(src, constructor.end() - 1)
                if not (local or hidden or HIDDEN.search(constructor["mods"])):
                    found.setdefault(("type", outer, name), []).append(names)
        else:
            pending = None
            receiver, _, name = match["fname"].strip().rpartition(".")
            names, pos = parameters(src, src.index("(", pos))
            if not (local or hidden) and re.fullmatch(r"\w+", name):
                found.setdefault(("extension" if receiver else "fun", outer, name), []).append(names)
    return found


def merged(sources):
    result = {}
    for source in sources:
        for key, signatures in declarations(source).items():
            result.setdefault(key, []).extend(signatures)
    return result


def call_pattern(key, old):
    """Matches a Swift call of the old signature, by its first argument label."""
    kind, outer, name = key
    labels = set()
    for names in old:
        labels.add(rf"{names[0]}\s*:" if names else r"\)")
    first = "|".join(sorted(labels))
    if kind == "type":
        qualified = rf"{outer[-1]}\.?{name}" if outer else name
        return re.compile(rf"(?<![\w]){qualified}(?:\.init)?\(\s*(?:{first})")
    if kind == "extension":
        return re.compile(rf"\b{name}\(")
    return re.compile(rf"\b{name}\(\s*(?:{first})")


def main(base, head=None):
    revs = [base, head] if head else [base]
    changed = set(git("diff", "--no-renames", "--name-only", *revs, "--").splitlines())
    if not head:
        changed |= set(git("ls-files", "--others", "--exclude-standard").splitlines())
    kotlin = sorted(f for f in changed if KOTLIN.search(f))
    if not kotlin:
        return

    def read(rev, path):
        if rev is None:
            return Path(path).read_text(errors="replace") if Path(path).is_file() else ""
        result = subprocess.run(["git", "show", f"{rev}:{path}"], capture_output=True, text=True, errors="replace")
        return result.stdout if result.returncode == 0 else ""

    before = merged(read(base, f) for f in kotlin)
    after = merged(read(head, f) for f in kotlin)
    gains = {}
    for key, signatures in after.items():
        old = before.get(key)
        if not old:
            continue
        # A signature kept as an overload leaves Swift compiling.
        lost = [names for names in old if names not in signatures]
        if not lost:
            continue
        known = {n for names in old for n in names}
        shortest = min(map(len, lost))
        added = [n for names in signatures if names not in old and len(names) > shortest for n in names if n not in known]
        if added:
            gains[key] = (list(dict.fromkeys(added)), lost)
    if not gains:
        return

    if head:
        swift = git("ls-tree", "-r", "--name-only", head, "--", "ios").splitlines()
    else:
        swift = git("ls-files", "--cached", "--others", "--exclude-standard", "--", "ios").splitlines()
    swift = [f for f in swift if f.endswith(".swift") and f not in changed]
    if head:
        batch = subprocess.run(
            ["git", "cat-file", "--batch"], input="".join(f"{head}:{f}\n" for f in swift).encode(), capture_output=True, check=True
        ).stdout
        sources, at = {}, 0
        for f in swift:
            end = batch.index(b"\n", at)
            size = int(batch[at:end].split()[-1])
            sources[f] = batch[end + 1 : end + 1 + size].decode(errors="replace")
            at = end + size + 2
    else:
        sources = {f: read(None, f) for f in swift}

    for key, (added, old) in sorted(gains.items()):
        kind, outer, name = key
        pattern = call_pattern(key, old)
        callers = [f for f, text in sources.items() if pattern.search(text)]
        if callers:
            label = ".".join((*outer, name))
            print(f"swift callers: {label}(+{', +'.join(added)}): {' '.join(callers)}")


if __name__ == "__main__":
    main(*sys.argv[1:3])
