#!/usr/bin/env bash
# Usage: ./bench.sh <flat|blocks|mixed|special|modded|empty> ["extra JVM args"]
#   PACK=BSL.zip ./bench.sh mixed       with a shader pack from run/shaderpacks; needs Iris and Sodium in run/mods
#   DIR=run/other ./bench.sh ...        in another game directory
# Takes about a minute. Results land in run/better2d-bench/ (frame times, screenshots, diff, JFR).
DIR=${DIR:-run}; cd "$(dirname "$0")" && mkdir -p $DIR/config
rm -f "$DIR/better2d-bench/$1".txt "$DIR/better2d-bench/$1"-*
if [ -n "$PACK" ] || [ -f $DIR/config/iris.properties ]; then
    touch $DIR/config/iris.properties
    sed -i '/^shaderPack=/d; /^enableShaders=/d' $DIR/config/iris.properties
    printf 'enableShaders=true\nshaderPack=%s\n' "$PACK" >> $DIR/config/iris.properties
fi
log=$DIR/bench.log; : > $log
timeout ${LIMIT:-120} ./gradlew ":1.21.1-neoforge:runClient" "-Pdir=$DIR" "-Pbench=$1" ${2:+"-Pjvm=$2"} --console=plain > $log 2>&1 &
job=$!
while kill -0 $job 2>/dev/null; do
    # These leave an error window open, which would otherwise sit there until the timeout
    if grep -qE "Incompatible mods found|Mod loading has failed|BENCH FAILED" $log; then sleep 1; kill $job; break; fi
    sleep 1
done
grep -E "BENCH|/ERROR|What went|Exception|error:|What went|requires|Using shaderpack" $log | cut -c1-${WIDTH:-260} | sed 's/.*BENCH //' | head -40
