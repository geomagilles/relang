#!/bin/sh
set -eu
cd "$(dirname "$0")/../build/releases"
dest=$(mktemp -d "$PWD/data.XXXXXX")
echo "$dest"
javac -proc:none -cp "$(cat patch/cp)" -d host ../../Runner.java ../../qualification/Measure.java ../../qualification/Traces.java
java -cp "host:$(cat patch/cp)" Traces > "$dest/states.csv"
clang -std=gnu17 -O3 -Wall -Wextra -Werror -Ipatch ../../qualification/measure.c -o measure -ldl
set -- loop-0
for size in 0 1024 10240 102400 1048576; do
    set -- "$@" "consume-$size" "retain-$size"
done
# Separate preflight processes verify both hosts before retaining any timing samples.
for run in 0 1 2 3 4 5; do
    order="c java"
    if [ $((run % 2)) -eq 1 ]; then order="java c"; fi
    for host in $order; do
        file="$dest/$host-$run.csv"
        if [ "$run" = 0 ]; then file=/dev/null; fi
        if [ "$host" = c ]; then
            ./measure patch/librelang.*[bo] "$@" > "$file"
        else
            java -Xmx1g --enable-native-access=ALL-UNNAMED -cp host Measure "$@" > "$file"
        fi
    done
done
python3 ../../qualification/report.py "$dest"
