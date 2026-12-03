#!/usr/bin/env python3
"""Copies the browser extension in tools/pc/ext into tools/pc/BackLifePC.cmd.

The computer script is one file that a person downloads and runs, so the extension travels
inside it, between two marker lines, and is written out to C:\\ProgramData\\BackLife\\ext
when the lock is turned on. Run this after changing anything in tools/pc/ext:

    python3 tools/pc/embed.py
"""
import base64
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
EXT = os.path.join(HERE, "ext")
CMD = os.path.join(HERE, "BackLifePC.cmd")
START = "# >>> extension files (written by tools/pc/embed.py from tools/pc/ext; do not edit here)"
END = "# <<< extension files"


def main():
    names = sorted(n for n in os.listdir(EXT) if os.path.isfile(os.path.join(EXT, n)))
    out = [START, "$ExtFiles = [ordered]@{}", "$ExtPictures = [ordered]@{}"]
    for name in names:
        if name.endswith(".png"):
            # a picture cannot sit in a text file as it is: base64, turned back into bytes on the PC
            data = base64.b64encode(open(os.path.join(EXT, name), "rb").read()).decode("ascii")
            out.append(f"$ExtPictures['{name}'] = '{data}'")
            continue
        text = open(os.path.join(EXT, name), encoding="utf-8").read().replace("\r\n", "\n").rstrip("\n")
        if any(ord(c) > 127 for c in text):
            sys.exit(f"{name}: only plain ASCII can go into the .cmd file")
        if any(line.startswith("'@") for line in text.split("\n")):
            sys.exit(f"{name}: a line starts with '@, which would end the PowerShell here-string")
        out += [f"$ExtFiles['{name}'] = @'", text, "'@"]
    out.append(END)
    block = "\n".join(out)

    s = open(CMD, newline="").read().replace("\r\n", "\n")
    if START not in s or END not in s:
        sys.exit("marker lines not found in BackLifePC.cmd")
    i = s.index(START)
    j = s.index(END) + len(END)
    s = s[:i] + block + s[j:]
    open(CMD, "w", newline="").write(s.replace("\n", "\r\n"))
    print(f"embedded {len(names)} files: {', '.join(names)}")


if __name__ == "__main__":
    main()
