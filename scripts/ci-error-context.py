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

decisive = re.compile(r"ERROR:|: error:")
general = re.compile(r"make: \*\*\*|undefined reference|fatal error|No such file or directory|: error:")
dhits = [i for i, l in enumerate(lines) if decisive.search(l)]
ghits = [i for i, l in enumerate(lines) if general.search(l)]

parts = []
if dhits:
    # Último error decisivo (meson ERROR: o error: del compilador): el
    # contexto amplio hacia atrás incluye el bloque "Code:/Command line:"
    # que meson imprime antes del stderr del check fallido.
    i = dhits[-1]
    parts += lines[max(0, i - 12): i + 6]
elif ghits:
    i = ghits[-1]
    parts += lines[max(0, i - 4): i + 8]
parts.append("=== TAIL ===")
parts += lines[-12:]

def trunc(l):
    return l[:110] + " ... " + l[-110:] if len(l) > 230 else l

block = "\n".join(trunc(l) for l in parts)
text = block.replace("%", "%25").replace("::", ": :").replace("\n", "%0A")
print(f"::error::{title}: {text[:3600]}")
