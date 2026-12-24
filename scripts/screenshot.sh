#!/usr/bin/env bash
# Saves a PNG of a screen of the app, on made-up workouts, with no phone or emulator. Works in cloud
# sessions too. Look at the PNG with the Read tool.
#
#   scripts/screenshot.sh [SCREEN] [--tap LABEL]... [--hold TEXT [--drag DP]] [--update] [--dark [--palette NAME]] [--out FILE]
#
#   SCREEN       workout (default), history, profile, exercises, body, settings
#   --tap LABEL  then tap what has this text or description; repeat to go deeper. A label that isn't
#                there fails with the list of what is.
#   --hold TEXT  then press and hold this text, and take the picture with the finger still down.
#   --drag DP    with --hold: move the finger this far down first (negative: up).
#   --update     as if a newer version were out, so the update prompt shows.
#   --dark       dark mode, in the colours a current Pixel makes from a purple wallpaper.
#   --palette N  with --dark: another wallpaper's colours, vibrantCyan or expressiveGreen (PhonePalettes.kt).
#   --out FILE   default: build/screenshots/SCREEN.png
set -euo pipefail
cd "$(dirname "$(realpath "$0")")/.."

screen=workout dark=0 out="" hold="" drag="" update=0 palette="" taps=()
while (($#)); do
  case "$1" in
    --tap) taps+=("${2:?--tap needs a label}"); shift ;;
    --hold) hold=${2:?--hold needs a text}; shift ;;
    --drag) drag=${2:?--drag needs a distance}; shift ;;
    --out) out=$(realpath -m "${2:?--out needs a file}"); shift ;;
    --dark) dark=1 ;;
    --palette) palette=${2:?--palette needs a name}; shift ;;
    --update) update=1 ;;
    -h|--help) sed -n '2,/^set -/{/^set -/!p}' "$0" | sed 's/^# \{0,1\}//'; exit 0 ;;
    -*) echo "unknown option: $1" >&2; exit 2 ;;
    *) screen=$1 ;;
  esac
  shift
done
case "$screen" in
  workout) path=() ;;
  history) path=(History) ;;
  profile) path=(Profile) ;;
  exercises) path=(Exercises) ;;
  body) path=(Profile Body) ;;
  settings) path=(Profile Settings) ;;
  *) echo "unknown screen: $screen (see --help)" >&2; exit 2 ;;
esac
out=${out:-$PWD/build/screenshots/$screen.png}
mkdir -p "$(dirname "$out")"
rm -f "$out"

[ -d /usr/lib/jvm/java-21-openjdk ] && export JAVA_HOME=${JAVA_HOME:-/usr/lib/jvm/java-21-openjdk}
SHOT_TAPS=$(printf '%s\n' ${path[@]+"${path[@]}"} ${taps[@]+"${taps[@]}"})
export SHOT_TAPS SHOT_OUT=$out SHOT_DARK=$dark SHOT_PALETTE=$palette SHOT_HOLD=$hold SHOT_DRAG=$drag SHOT_UPDATE=$update
# One Gradle build at a time on this machine, whichever app it's for.
lock=$HOME/.cache/phantom-android-gradle.lock
mkdir -p "$(dirname "$lock")"
if ! log=$(flock "$lock" ./gradlew :app:testDebugUnitTest --tests '*.Screenshot' --rerun --no-daemon -q 2>&1) || [ ! -s "$out" ]; then
  report=$(ls app/build/test-results/testDebugUnitTest/*Screenshot.xml 2>/dev/null || true)
  { [ -n "$report" ] && rg -oN -m1 '<failure message="[^"]*' "$report" 2>/dev/null | sed 's/^<failure message="//; s/&quot;/"/g' | cut -c1-600; } || printf '%s\n' "$log" | grep -v '^w: ' | tail -30
  echo "error: no screenshot saved" >&2
  exit 1
fi
echo "$out"
