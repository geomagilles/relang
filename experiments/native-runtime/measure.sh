#!/bin/sh
set -eu
cd "$(dirname "$0")"
root="$PWD/build"
mode=${1:-primary}
case "$mode" in
    primary|paired) ;;
    *) echo "Usage: ./measure.sh [primary|paired]" >&2; exit 1 ;;
esac
out=$(mktemp -d "$root/$mode.XXXXXX")
echo "Writing $out"
clang -std=gnu17 -Wall -Wextra -Werror -O3 -Ibuild/runtime bodies.c -o "$root/bodies"
javac -d "$root/host" Runner.java BodyBench.java
header=run,host,body_bytes,cycle,stage,input_bytes,output_bytes,ns,input_ns,parse_state_ns,step_and_checks_ns,serialize_state_ns,output_ns,event_ns

measure() {
    host=$1
    variant=$2
    dest=$3
    dir="$root"
    if [ "$variant" = bulk ]; then dir="$root/bulk"; fi
    echo "$host $variant run $run"
    file="$dest/$host.csv"
    if [ "$run" -eq 1 ]; then echo "$header" > "$file"; fi
    if [ "$host" = java ]; then
        (cd "$dir/runtime" && java -Xmx1g --enable-native-access=ALL-UNNAMED -cp "$root/host" BodyBench "$run") >> "$file"
    else
        (cd "$dir" && "$root/bodies" "$host" "$run" "$variant") >> "$file"
    fi
}

if [ "$mode" = primary ]; then
    for run in 1 2 3 4 5; do
        if [ $((run % 2)) -eq 1 ]; then order="native java"; else order="java native"; fi
        for host in $order; do measure "$host" reference "$out"; done
    done
    for run in 1 2 3; do measure profile profile "$out"; done
    python3 summarize.py "$out"
else
    mkdir "$out/reference" "$out/bulk"
    for run in 1 2 3 4 5; do
        if [ $((run % 2)) -eq 1 ]; then order="reference bulk"; else order="bulk reference"; fi
        for host in native java; do
            for variant in $order; do measure "$host" "$variant" "$out/$variant"; done
        done
    done
    python3 summarize.py "$out/reference" --paired
    python3 summarize.py "$out/bulk" --paired
    python3 compare.py "$out"
fi
