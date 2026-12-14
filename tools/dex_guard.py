#!/usr/bin/env python3
"""Fail the build if any app method exceeds 255 registers.

A method over 255 registers fails ART's verifier at launch on a real
device, while CI unit tests running on the JVM do not catch it. This
guard runs after assembleDebug in the workflow.

Usage: python3 tools/dex_guard.py app/build/outputs/apk/debug/app-debug.apk
"""

import sys

sys.path.insert(0, __file__.rsplit("/", 1)[0])

from dexutil import dex_files_in_apk

MAX_REGISTERS = 255


def main(argv):
    if len(argv) != 2:
        print("usage: dex_guard.py <apk>", file=sys.stderr)
        return 2
    offenders = []
    for dex in dex_files_in_apk(argv[1]):
        for class_desc, name, registers in dex.method_registers():
            if registers > MAX_REGISTERS:
                offenders.append("%s->%s (%d registers)" % (class_desc, name, registers))
    if offenders:
        print("dex guard FAILED: %d method(s) exceed %d registers:" % (len(offenders), MAX_REGISTERS))
        for item in offenders:
            print("  " + item)
        return 1
    print("dex guard passed: no method exceeds %d registers." % MAX_REGISTERS)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
