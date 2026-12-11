#!/usr/bin/env python3
"""PreToolUse hook: block starting an Android emulator (the machine can't handle one).

Tokenizes the command like a shell, so quoted text (commit messages, rg patterns) is never
mistaken for a command, while wrappers (nohup, timeout, env, VAR=x, sudo, bash -c, eval,
xargs, $(...)) are looked through. Exit 2 blocks the call.
"""
import json
import os
import re
import shlex
import sys

MSG = ("Blocked: never start an Android emulator or install system images on this machine "
       "(not enough RAM). Use the Pixel 9 over adb (device-tester agent).")

BLOCKED = re.compile(r"^(emulator(64)?(-[\w-]+)?|avdmanager|qemu-system-[\w-]+)$")
SEPARATORS = {";", "&", "&&", "|", "||", "|&", ";;", "(", ")", "{", "}", "!"}
KEYWORDS = {"then", "do", "else", "elif", "if", "while", "until", "time", "exec", "command",
            "builtin", "nohup", "setsid", "caffeinate", "unbuffer"}
# Wrappers whose options may take a value; leading non-option args to skip before the command.
WRAPPERS = {
    "sudo": ({"-u", "-g", "-C", "-D", "-h", "-p", "-r", "-t", "-U"}, 0),
    "doas": ({"-u", "-C"}, 0),
    "env": ({"-u", "-C", "-S"}, 0),
    "timeout": ({"-s", "-k", "--signal", "--kill-after"}, 1),
    "nice": ({"-n", "--adjustment"}, 0),
    "ionice": ({"-c", "-n", "-p"}, 0),
    "stdbuf": ({"-i", "-o", "-e"}, 0),
    "taskset": (set(), 1),
    "chrt": (set(), 1),
    "flock": ({"-w", "-E"}, 1),
    "xargs": ({"-I", "-n", "-P", "-L", "-d", "-E", "-s", "-a"}, 0),
    "watch": ({"-n", "-d"}, 0),
    "strace": ({"-o", "-e", "-p"}, 0),
}
SHELLS = {"sh", "bash", "zsh", "dash", "ksh", "fish", "su", "script"}
ASSIGN = re.compile(r"^[A-Za-z_][A-Za-z0-9_]*=")
HEREDOC = re.compile(r"<<-?\s*(['\"]?)([A-Za-z_][\w-]*)\1")
SUBST = re.compile(r"\$\(([^()]*(?:\([^()]*\)[^()]*)*)\)|`([^`]*)`")


def strip_heredocs(cmd):
    """Drop heredoc bodies (e.g. commit messages fed with <<'EOF'); keep the rest."""
    out, lines, i = [], cmd.split("\n"), 0
    while i < len(lines):
        line = lines[i]
        out.append(line)
        i += 1
        for m in HEREDOC.finditer(line):
            tag = m.group(2)
            while i < len(lines) and lines[i].strip() != tag:
                i += 1
            i += 1
    return "\n".join(out)


def tokens(cmd):
    # Newlines end a command (inside quotes the ";" stays part of the quoted word).
    cmd = cmd.replace("\\\n", " ").replace("\n", " ; ")
    lex = shlex.shlex(cmd, posix=True, punctuation_chars=";&|()<>")
    lex.whitespace_split = True
    lex.commenters = "#"
    return list(lex)


def blocked_simple(words, depth):
    """Check one simple command (list of words)."""
    i = 0
    while i < len(words):
        w = words[i]
        if ASSIGN.match(w) or w in KEYWORDS:
            i += 1
            continue
        if set(w) <= set("<>&"):  # leading redirection: skip it and its target
            i += 2
            continue
        if w.isdigit() and i + 1 < len(words) and set(words[i + 1]) <= set("<>&"):
            i += 1
            continue
        base = os.path.basename(w)
        if base in WRAPPERS:
            takes_value, positional = WRAPPERS[base]
            i += 1
            while i < len(words) and (words[i].startswith("-") or ASSIGN.match(words[i])):
                opt = words[i]
                i += 1
                if opt in takes_value and i < len(words):
                    i += 1
            i += positional
            continue
        if base in SHELLS or base == "eval":
            rest = words[i + 1:]
            if base == "eval":
                return blocked(" ".join(rest), depth + 1)
            for j, a in enumerate(rest):
                if a.startswith("-") and not a.startswith("--") and "c" in a[1:]:
                    if j + 1 < len(rest) and blocked(rest[j + 1], depth + 1):
                        return True
                    break
            return False
        if BLOCKED.match(base):
            return True
        if base == "sdkmanager":
            return any("system-images" in a for a in words[i + 1:])
        return False
    return False


def blocked(cmd, depth=0):
    if depth > 8:
        return False
    cmd = strip_heredocs(cmd)
    # Command substitutions run wherever they appear, even inside double quotes.
    for m in SUBST.finditer(cmd):
        if blocked(m.group(1) if m.group(1) is not None else m.group(2), depth + 1):
            return True
    try:
        toks = tokens(cmd)
    except ValueError:  # unbalanced quotes: fall back to a plain word search
        return bool(re.search(r"(^|[\s;&|(/\"'])(emulator|avdmanager)(\s|$)", cmd))
    words = []
    for t in toks + [";"]:
        if t in SEPARATORS or (t and set(t) <= set(";&|()")):
            if words and blocked_simple(words, depth):
                return True
            words = []
        else:
            words.append(t)
    return False


def main():
    try:
        cmd = json.load(sys.stdin).get("tool_input", {}).get("command", "") or ""
    except Exception:
        return 0
    if blocked(cmd):
        print(MSG, file=sys.stderr)
        return 2
    return 0


if __name__ == "__main__":
    sys.exit(main())
