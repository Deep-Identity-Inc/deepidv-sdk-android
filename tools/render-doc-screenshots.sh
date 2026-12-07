#!/usr/bin/env bash
# Renders the documentation screenshots of the Android SDK: the real Compose
# screens under Robolectric (deepidv/src/docsScreenshots), on a drawn Android
# phone or tablet, scaled to the sizes of the iOS images they stand beside.
#
# Usage: tools/render-doc-screenshots.sh [output-dir]   (default: build/doc-screenshots)
#   JAVA_HOME and ANDROID_HOME must point at a JDK 17 and an Android SDK.
#   Needs ImageMagick 7 (magick) and the webp tools (cwebp, img2webp).
#   With DOCS_IOS_IMAGES set to the docs repo's images/ios folder (and dwebp
#   and webpmux installed), also writes review/compare-*.png: each Android
#   image beside its iOS original.
#
# The renders run only with -PdocsScreenshots; the normal unit tests never see them.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
OUT="${1:-$ROOT/build/doc-screenshots}"
mkdir -p "$OUT"
OUT="$(cd "$OUT" && pwd)"
RAW="$ROOT/deepidv/build/doc-screenshots/raw"
WORK="$ROOT/deepidv/build/doc-screenshots/work"
QUALITY=88
FONT="${DOCS_LABEL_FONT:-/System/Library/Fonts/Supplemental/Arial.ttf}"

for tool in magick cwebp img2webp; do
    command -v "$tool" >/dev/null || { echo "render-doc-screenshots: $tool is not installed" >&2; exit 1; }
done

rm -rf "$RAW" "$WORK"
mkdir -p "$RAW" "$WORK"
(cd "$ROOT" && ./gradlew --console=plain :deepidv:testDebugUnitTest -PdocsScreenshots "-PdocsScreenshotsOut=$RAW")

# The renders are opaque; the device's rounded corners become transparent here.
# Phones are 1600 x 3470 px with a 184 px corner (46 dp at 4x); tablets
# 2688 x 2016 px with a 52 px corner (26 dp at 2x).
magick -size 1600x3470 xc:black -fill white -draw "roundrectangle 0,0 1599,3469 184,184" "$WORK/phone-mask.png"
magick -size 2688x2016 xc:black -fill white -draw "roundrectangle 0,0 2687,2015 52,52" "$WORK/tablet-mask.png"

# cut <raw name> <mask> <width>x<height> <png out>: masked, then scaled with Lanczos.
cut() {
    magick "$RAW/$1.png" "$WORK/$2-mask.png" -alpha off -compose CopyOpacity -composite \
        -filter Lanczos -resize "$3!" "$4"
}

webp() {
    cwebp -quiet -q "$QUALITY" -alpha_q 100 -m 6 -sharp_yuv "$1" -o "$2"
}

# Single screens: 640 x 1388.
SINGLES=(
    document-capture-captured document-capture-checking document-capture-done document-capture-find
    document-capture-flip document-capture-health-card document-capture-hold-still document-capture-passport
    document-capture-permission document-capture-picker document-capture-tips document-capture-upside-down
    document-capture-wrong-document
    liveness-flash liveness-passed liveness-position liveness-retry liveness-ring
    reverify-checking reverify-failed reverify-getting-ready
    selfie-hold-still selfie-position selfie-taken
    workflow-preparing-light workflow-retry-light workflow-submitting-light workflow-thank-you-light
)
for name in "${SINGLES[@]}"; do
    cut "$name" phone 640x1388 "$WORK/$name.png"
    webp "$WORK/$name.png" "$OUT/$name.webp"
done

# Tablets: 1400 x 1050.
for name in document-capture-ipad liveness-ipad; do
    cut "$name" tablet 1400x1050 "$WORK/$name.png"
    webp "$WORK/$name.png" "$OUT/$name.webp"
done

# Animations: 400 x 867, looping, with the iOS frame timings.
# animate <name> <frames> <ms per frame>
animate() {
    local name="$1" frames="$2" ms="$3" args=() i
    for ((i = 1; i <= frames; i++)); do
        cut "$name.$i" phone 400x867 "$WORK/$name.$i.png"
        args+=(-d "$ms" "$WORK/$name.$i.png")
    done
    img2webp -loop 0 -lossy -q "$QUALITY" -m 6 "${args[@]}" -o "$OUT/$name.webp" >/dev/null 2>&1
}
animate document-capture-sequence 9 600
animate liveness-ring-sequence 11 180

# Composites: 360 x 780 phones 32 px apart on a transparent canvas, as the iOS ones.
# composite <name> <columns> <rows> <panel raw names...>
composite() {
    local name="$1" columns="$2" rows="$3" i=0 args=()
    shift 3
    local width=$((columns * 360 + (columns - 1) * 32)) height=$((rows * 780 + (rows - 1) * 32))
    for panel in "$@"; do
        cut "$panel" phone 360x780 "$WORK/$name.panel$i.png"
        args+=("$WORK/$name.panel$i.png" -geometry "+$(((i % columns) * 392))+$(((i / columns) * 812))" -composite)
        i=$((i + 1))
    done
    magick -size "${width}x${height}" xc:none "${args[@]}" "$WORK/$name.png"
    webp "$WORK/$name.png" "$OUT/$name.webp"
}
composite overview-flow 4 1 document-capture-hold-still selfie-taken liveness-ring workflow-thank-you-light
composite document-capture-adjust 4 1 document-capture-adjust.{1,2,3,4}
composite languages-compare 3 1 languages-compare.{1,2,3}
composite appearance-light-dark 2 1 appearance-light-dark.{1,2}
composite branding-compare 3 2 branding-compare.{1,2,3,4,5,6}

echo "render-doc-screenshots: wrote $(ls "$OUT"/*.webp | wc -l | tr -d ' ') images to $OUT"

# Review sheets: each Android image beside its iOS original.
if [ -n "${DOCS_IOS_IMAGES:-}" ] && [ -d "$DOCS_IOS_IMAGES" ]; then
    REVIEW="$OUT/review"
    PAIRS="$WORK/pairs"
    mkdir -p "$REVIEW" "$PAIRS"
    # decode <webp> <png>: the first frame, composed in full, for an animation.
    decode() {
        if webpmux -info "$1" 2>/dev/null | grep -q animation; then
            webpmux -get frame 1 "$1" -o "$WORK/frame.webp" >/dev/null 2>&1
            dwebp -quiet "$WORK/frame.webp" -o "$2"
        else
            dwebp -quiet "$1" -o "$2"
        fi
    }
    # pair <name>: iOS left, Android right, labelled.
    pair() {
        decode "$DOCS_IOS_IMAGES/$1.webp" "$WORK/ios.png"
        decode "$OUT/$1.webp" "$WORK/android.png"
        magick montage -font "$FONT" -pointsize 22 -background white \
            -label "iOS" "$WORK/ios.png" -label "Android" "$WORK/android.png" \
            -tile 2x1 -geometry +12+8 "$WORK/pair.png"
        magick "$WORK/pair.png" -font "$FONT" -pointsize 26 -background white \
            label:"$1" +swap -gravity center -append +set label "$PAIRS/$1.png"
    }
    for name in "${SINGLES[@]}" document-capture-sequence liveness-ring-sequence; do pair "$name"; done
    for name in overview-flow document-capture-adjust languages-compare appearance-light-dark \
        branding-compare document-capture-ipad liveness-ipad; do pair "$name"; done

    # Five single screens to a sheet, so the text stays readable.
    sheet=1
    batch=()
    flush() {
        [ "${#batch[@]}" -gt 0 ] || return 0
        magick montage -font "$FONT" "${batch[@]}" -tile "${#batch[@]}x1" -geometry +16+16 -background '#d8d8d8' \
            "$REVIEW/compare-$(printf %02d "$sheet").png"
        sheet=$((sheet + 1))
        batch=()
    }
    for name in "${SINGLES[@]}" document-capture-sequence liveness-ring-sequence; do
        batch+=("$PAIRS/$name.png")
        [ "${#batch[@]}" -lt 5 ] || flush
    done
    flush
    for name in overview-flow document-capture-adjust languages-compare appearance-light-dark \
        branding-compare document-capture-ipad liveness-ipad; do
        batch=("$PAIRS/$name.png")
        flush
    done
    echo "render-doc-screenshots: review sheets in $REVIEW"
fi
