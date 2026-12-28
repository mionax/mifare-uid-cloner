#!/usr/bin/env python3
"""Redirect the AOSP `content` CLI's System.out/System.err to a file.

Why:
  When app_process runs the content CLI from a minimal root shell (uid 0), its
  Java stdout sometimes vanished; redirecting System.out to a world-writable
  file inside the app's main() makes the output capturable. This is a small
  reproducibility helper for the writeup; our main tool is vtool.

Usage:
  1. Pull /system/framework/content.jar from the device and unzip classes.dex.
  2. baksmali disassemble classes.dex -o content_smali
  3. python3 patch_content_cli.py content_smali /data/local/tmp/rootout
  4. smali assemble content_smali -o content_patched.dex
  5. cp content_patched.dex classes.dex && zip -j content_patched.jar classes.dex
  6. push, then run inside the root shell:
       . /data/local/tmp/rootenv.sh
       CLASSPATH=/data/local/tmp/content_patched.jar app_process \
         /system/bin com.android.commands.content.Content query --uri <URI>

Requires a baksmali/smali release with `disassemble` / `assemble` commands.
"""
import sys
from pathlib import Path


def main() -> int:
    if len(sys.argv) < 2:
        print(__doc__)
        return 2
    smali_dir = Path(sys.argv[1])
    out_path = sys.argv[2] if len(sys.argv) > 2 else "/data/local/tmp/rootout"
    target = smali_dir / "com" / "android" / "commands" / "content" / "Content.smali"
    s = target.read_text(encoding="utf-8")

    old = (
        ".method public static main([Ljava/lang/String;)V\n"
        "    .registers 3\n"
        "    .param p0, \"args\"    # [Ljava/lang/String;\n"
    )
    new = (
        ".method public static main([Ljava/lang/String;)V\n"
        "    .registers 6\n"
        "    .param p0, \"args\"    # [Ljava/lang/String;\n"
        "\n"
        f"    const-string v2, \"{out_path}\"\n"
        "    new-instance v3, Ljava/io/FileOutputStream;\n"
        "    invoke-direct {v3, v2}, Ljava/io/FileOutputStream;-><init>(Ljava/lang/String;)V\n"
        "    new-instance v4, Ljava/io/PrintStream;\n"
        "    const/4 v2, 0x1\n"
        "    invoke-direct {v4, v3, v2}, Ljava/io/PrintStream;-><init>(Ljava/io/OutputStream;Z)V\n"
        "    invoke-static {v4}, Ljava/lang/System;->setOut(Ljava/io/PrintStream;)V\n"
        "    invoke-static {v4}, Ljava/lang/System;->setErr(Ljava/io/PrintStream;)V\n"
        "\n"
    )
    if old not in s:
        print("pattern not found; Content.smali layout differs", file=sys.stderr)
        return 1
    target.write_text(s.replace(old, new, 1), encoding="utf-8")
    print(f"patched {target} -> System.out/err => {out_path}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
