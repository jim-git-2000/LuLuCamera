#!/usr/bin/env bash
# 保持 CI 原有任务和退出码。在报告尚未生成时也能从 Actions 摘要定位失败行。
set -euo pipefail
log=$(mktemp)
trap 'rm -f "$log"' EXIT
if ./gradlew --console=plain -PLULU_API_BASE_URL="$LULU_API_BASE_URL" "$@" 2>&1 | tee "$log"; then
    exit 0
else
    status=$?
fi
python3 - "$log" <<'PY'
import os
from pathlib import Path
import re
import sys

lines = Path(sys.argv[1]).read_text(errors="replace").splitlines()
errors = [line for line in lines if not line.startswith("w: ") and re.search(
    r"^e: |^Build file |^.+ FAILED$|: error: |^.*Error: |^.*Exception: ", line
)]
if "* What went wrong:" in lines:
    start = lines.index("* What went wrong:") + 1
    for line in lines[start:]:
        if line.startswith("* "):
            break
        if line.strip():
            errors.append(line)
if not errors:
    errors = lines[-18:]
for message in list(dict.fromkeys(errors))[:10]:
    message = message.replace(os.environ["LULU_API_BASE_URL"], "[service]")
    message = re.sub(r"https?://\S+", "[url]", message)
    print("::error title=Gradle::" + message[:850].replace("%", "%25"))
PY
exit "$status"
