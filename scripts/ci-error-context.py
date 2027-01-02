#!/usr/bin/env python3
"""Imprime UNA annotation ::error:: multilínea con el contexto del último
error reconocible (meson ERROR:, make ***, error: de compilador) más la
cola del log. Pensado para logs de build en CI: las annotations por línea
se cortan a las primeras 10, y una annotation tiene ~3800 chars útiles.

Uso: ci-error-context.py <logfile> [titulo]
"""
import re
import sys

path = sys.argv[1]
title = sys.argv[2] if len(sys.argv) > 2 else "error de build"
lines = open(path, errors="replace").read().splitlines()

pat = re.compile(r"ERROR:|error:|make: \*\*\*|Error [0-9]|undefined reference|fatal error|No such file or directory")
hits = [i for i, l in enumerate(lines) if pat.search(l)]

parts = []
if hits:
    i = hits[-1]
    parts += lines[max(0, i - 4): i + 8]
parts.append("=== TAIL ===")
parts += lines[-12:]

block = "\n".join(l[:220] for l in parts)
text = block.replace("%", "%25").replace("::", ": :").replace("\n", "%0A")
print(f"::error::{title}: {text[:3600]}")
