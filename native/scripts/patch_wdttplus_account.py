from pathlib import Path
import re
import sys

root = Path(sys.argv[1])
marks = re.compile(r"\b[a-z][a-z0-9]*AccountCreds\b")
env = re.compile(r"([A-Za-z0-9]+)_TURN_ACCOUNT_(URL|KEY)")
for path in sorted(root.rglob("*.go")):
    source = path.read_text(encoding="utf-8")
    updated = env.sub(r"FRAMECRAFT_TURN_ACCOUNT_\2", source)
    updated = marks.sub("framecraftAccountCreds", updated)
    if updated != source:
        path.write_text(updated, encoding="utf-8", newline="\n")
for path in sorted(root.glob("*_account.go")):
    if "framecraftAccountCreds" in path.read_text(encoding="utf-8"):
        target = path.with_name("framecraft_account.go")
        if target != path:
            path.rename(target)
