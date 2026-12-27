#!/usr/bin/env bash
# Usage: ./build.sh <lsd.jar dumped from an MH2p_ER_AUG35_P2711 unit>
# Needs: JDK 17+, python3, curl, zip, unzip, shasum.
set -euo pipefail

ASM_URL=https://repo1.maven.org/maven2/org/ow2/asm/asm/9.7/asm-9.7.jar
ASM_SHA1=073d7b3086e14beb604ced229c302feff6449723
MODKIT_COMMIT=82f9452401022a4a5deadbbb4aaa86fdf7ce71fb   # LawPaul/MH2p_SD_ModKit "ModKit v2"
MODKIT_TREE_SHA256=d80c0d64f08e7ba3a1fe7e6c74a8573c869e66f1b347197f4204e94aadc3ae93
MANAGER=de/audi/app/car/bl/sys/mgr/drivingcharacteristics/spoiler/DrivingCharacteristicsSpoilerAccessManager
MANAGER_SHA256=e2722de82ff2f5584a62bff050cacc3eb7dce9fcd6cc550477d925a92ff5dee2   # stock class in AUG35 P2711

[[ $# -eq 1 && -f $1 ]] || { echo "usage: $0 <lsd.jar>" >&2; exit 2; }
LSD_IN=$(cd "$(dirname "$1")" && pwd)/$(basename "$1")
ROOT=$(cd "$(dirname "$0")" && pwd)
VERSION=$(cat "$ROOT/version.txt")   # maintained by release-please
B=$ROOT/build
rm -rf "$B" && mkdir -p "$B"/{tools,v52,classes,tool,test,jar,card}
cd "$ROOT"

echo "== ASM"
curl -fsSL -o "$B/tools/asm.jar" "$ASM_URL"
echo "$ASM_SHA1  $B/tools/asm.jar" | shasum -a 1 -c -

echo "== lsd.jar"
# Dumps from the unit often carry a few damaged entries, which javac rejects. Keep only the readable classes.
python3 -I - "$LSD_IN" "$B/lsd-classes.jar" <<'EOF'
import sys, zipfile
src = zipfile.ZipFile(sys.argv[1])
dst = zipfile.ZipFile(sys.argv[2], "w", zipfile.ZIP_DEFLATED)
good = bad = 0
for info in src.infolist():
    if not info.filename.endswith(".class"):
        continue
    try:
        dst.writestr(info.filename, src.read(info)); good += 1
    except Exception:
        bad += 1
dst.close()
print("classes %d, unreadable %d" % (good, bad))
EOF
(cd "$B/jar" && unzip -q "$B/lsd-classes.jar" "$MANAGER.class")
echo "$MANAGER_SHA256  $B/jar/$MANAGER.class" | shasum -a 256 -c - \
    || { echo "error: the manager class differs from AUG35 P2711; this build supports only that firmware" >&2; exit 1; }

echo "== compile"
javac -nowarn --release 8 -cp "$B/lsd-classes.jar" -d "$B/v52" src/mod/spoilermemory/SpoilerMemory.java
javac -nowarn -cp "$B/tools/asm.jar" -d "$B/tool" tools/Patcher.java
P() { java -cp "$B/tool:$B/tools/asm.jar" Patcher "$@"; }
(cd "$B/v52" && find . -name '*.class') | while read -r f; do
    mkdir -p "$B/classes/$(dirname "$f")"
    P v48 "$B/v52/$f" "$B/classes/$f"
done
# J9 on the unit runs class version 48. These constructs need 49+ or newer runtime classes.
if javap -c -p -cp "$B/classes" $(cd "$B/classes" && find . -name '*.class' | sed 's|^\./||;s|\.class$||;s|/|.|g') \
        | grep -E 'ldc.*class |StringBuilder|invokedynamic|NestHost|NestMembers'; then
    echo "error: class uses a construct that version 48 does not allow" >&2; exit 1
fi

echo "== patch manager"
P patch "$B/jar/$MANAGER.class" "$B/jar/$MANAGER.patched"
mv "$B/jar/$MANAGER.patched" "$B/jar/$MANAGER.class"
mkdir -p "$B/stock/$(dirname "$MANAGER")"
(cd "$B/stock" && unzip -q -o "$B/lsd-classes.jar" "$MANAGER.class")
# The only allowed change: "aload_0; invokestatic SpoilerMemory.attach" before each constructor return.
CHANGES=$(diff <(javap -c -p -cp "$B/stock" "${MANAGER//\//.}" | sed -E 's/^ +[0-9]+: //;s/#[0-9]+/#/g;s/ +/ /g') \
               <(javap -c -p -cp "$B/jar" "${MANAGER//\//.}" | sed -E 's/^ +[0-9]+: //;s/#[0-9]+/#/g;s/ +/ /g') | grep -E '^[<>]' || true)
EXPECTED=$'> aload_0\n> invokestatic # // Method mod/spoilermemory/SpoilerMemory.attach:(Ljava/lang/Object;)V'
if [[ "$CHANGES" != "$EXPECTED" ]]; then
    echo "error: unexpected patch diff:" >&2; echo "$CHANGES" >&2; exit 1
fi
echo "$CHANGES"
cp -R "$B/classes/mod" "$B/jar/"
(cd "$B/jar" && zip -qrX "$B/SpoilerMemory.jar" mod de)

echo "== test"
javac -nowarn --release 8 -cp "$B/classes:$B/lsd-classes.jar" -d "$B/test" test/SpoilerMemoryTest.java test/LoadTest.java
java -Xverify:all -cp "$B/test:$B/SpoilerMemory.jar:$B/lsd-classes.jar" LoadTest "${MANAGER//\//.}"
FAIL=0
while read -r scenario memory expected; do
    dir=$(mktemp -d "$B/test/run.XXXX")
    got=$(java -Xverify:all -Dspoilermemory.dir="$dir" -cp "$B/test:$B/SpoilerMemory.jar:$B/lsd-classes.jar" \
        mod.spoilermemory.SpoilerMemoryTest "$scenario" "$memory" | tail -1)
    [[ $scenario == null-ctrl ]] && ! grep -q 'ERROR restore' "$dir/Logs/spoiler_memory.log" && got="$got (no ERROR in log)"
    if [[ "$got" == "$scenario $expected" ]]; then echo "ok   $got"; else echo "FAIL $got (want: $expected)"; FAIL=1; fi
done <<'EOF'
attach 1 subscriptions=3 remembered=true memory=1
remember-extend none sent=[] memory=1
early-press 0 sent=[] memory=1
early-press-stale 1 sent=[] memory=1
null-ctrl 1 sent=[] memory=1
restore 1 sent=[true, false] memory=1
restore-hold 1 sent=[true, false, true, false] memory=1
hold-blocked 1 sent=[true, false] memory=1
blocked 1 sent=[] memory=1
boot-extended 1 sent=[] memory=0
auto-move 1 sent=[] memory=1
ctrl-throws 1 sent=[true, false] memory=1
EOF
[[ $FAIL -eq 0 ]] || exit 1

echo "== card zip"
curl -fsSL "https://codeload.github.com/LawPaul/MH2p_SD_ModKit/tar.gz/$MODKIT_COMMIT" | tar -xz -C "$B"
MK=$B/MH2p_SD_ModKit-$MODKIT_COMMIT
TREE=$(cd "$MK" && find Data Meta -type f | LC_ALL=C sort | xargs shasum -a 256 | shasum -a 256 | cut -d' ' -f1)
[[ $TREE == "$MODKIT_TREE_SHA256" ]] || { echo "error: ModKit Data/Meta changed upstream ($TREE)" >&2; exit 1; }
cp -R "$MK/Data" "$MK/Meta" "$MK/Logs" "$B/card/"
cp "$MK/LICENSE.md" "$B/card/LICENSE-ModKit.md"
cp "$MK/README.md" "$B/card/README-ModKit.md"
cp -R modkit/Mods "$B/card/"
cp "$B/SpoilerMemory.jar" "$B/card/Mods/SpoilerMemory/Update/"
cp README.md "$B/card/README-SpoilerMemory.md"
mkdir -p "$ROOT/dist"
OUT=$ROOT/dist/mh2p-spoiler-memory-$VERSION-AUG35-P2711.zip
rm -f "$OUT"
(cd "$B/card" && zip -qrX "$OUT" .)
shasum -a 256 "$OUT" "$B/SpoilerMemory.jar"
