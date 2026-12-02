# Finds OmniLand's overlay windows in `adb shell dumpsys window windows`.
#
#   awk -v pkg=io.github.andrasulthan_alt.omniland -f island-window.awk dump.txt
#
# Prints one line per TYPE_ACCESSIBILITY_OVERLAY window owned by pkg:
#   <island> <left> <top> <right> <bottom> <width> <height> <visibility>
# island is 1 for the island itself (the only window with FLAG_WATCH_OUTSIDE_TOUCH;
# the "second activity" bubble doesn't have it). visibility is the root view's
# visibility as WindowManager sees it: 0x0 visible, 0x4 invisible, 0x8 gone.
# Plain POSIX awk (mawk on Ubuntu runners).

function reset() {
    inwin = 0; mine = 0; ovl = 0; island = 0
    vis = "?"; isvis = ""
    l = ""; t = ""; r = ""; b = ""
}

function flush(   v) {
    if (inwin && mine && ovl) {
        v = vis
        if (v == "?" && isvis != "") v = (isvis == "true") ? "0x0" : "0x4"
        if (l == "") { l = -1; t = -1; r = -1; b = -1 }
        print island, l, t, r, b, r - l, b - t, v
    }
    reset()
}

BEGIN { reset() }

/^[ \t]*Window #[0-9]+ Window\{/ { flush(); inwin = 1; next }

# A new top-level section or a 2-space key after the window list ends the block.
/^[^ \t]/ || /^  [^ ]/ { flush(); next }

!inwin { next }

{
    p = index($0, "package=" pkg)
    if (p) {
        c = substr($0, p + length("package=" pkg), 1)
        if (c == " " || c == "") mine = 1
    }
    # Some versions print the type by name, others as its number (2032).
    if (index($0, "ty=ACCESSIBILITY_OVERLAY") || match($0, /ty=2032([^0-9]|$)/)) ovl = 1
    if (index($0, "WATCH_OUTSIDE_TOUCH")) island = 1
    if (match($0, /mViewVisibility=0x[0-9a-fA-F]+/)) vis = substr($0, RSTART + 16, RLENGTH - 16)
    if (match($0, /isVisible=(true|false)/)) isvis = substr($0, RSTART + 10, RLENGTH - 10)
    # API 30+: "Frames: parent=[..] display=[..] frame=[l,t][r,b] ..."; older: "mFrame=[l,t][r,b]".
    if (l == "" && match($0, /(mFrame| frame)=\[-?[0-9]+,-?[0-9]+\]\[-?[0-9]+,-?[0-9]+\]/)) {
        s = substr($0, RSTART, RLENGTH)
        sub(/^[^[]*\[/, "", s)
        sub(/\]$/, "", s)
        gsub(/\]\[/, ",", s)
        split(s, a, ",")
        l = a[1]; t = a[2]; r = a[3]; b = a[4]
    }
}

END { flush() }
