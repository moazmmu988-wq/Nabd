#!/usr/bin/env bash
# The one line the hunt workflow gives the emulator, and the reason it exists.
#
# The runner feeds the `script:` value to sh one line at a time, so the workflow cannot carry the
# choice of hunt inline. It names the script in HUNT_SCRIPT instead, and this picks the right
# interpreter: bash for a .sh hunt, python3 for a .py one. With nothing named it runs the commands
# hunt, which is the one that covers the most ground.
set -u

script="${HUNT_SCRIPT:-tools/hunt-commands.py}"
args="${HUNT_ARGS:-}"

echo "hunt: $script${args:+ $args}"

case "$script" in
  *.sh) exec bash "$script" $args ;;
  *.py) exec python3 "$script" $args ;;
  *) echo "hunt: do not know how to run $script (expected .sh or .py)"; exit 1 ;;
esac
