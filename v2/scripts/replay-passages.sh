#!/usr/bin/env bash
set -euo pipefail
umask 077

draft=""
if [[ $# -eq 3 && $1 == --draft ]]; then
    draft=$(cd -- "$(dirname -- "$2")" && pwd)/$(basename -- "$2")
elif [[ $# -ne 3 && ( $# -ne 4 || ! $4 =~ ^[JK]$ ) ]]; then
    printf '%s\n' '用法: replay-passages.sh RUN_DIRECTORY dev|blind ASSISTANT_JAR [J|K] 或 --draft FIXTURE ASSISTANT_JAR' >&2
    exit 2
fi

tool_dir=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
if [[ -z ${draft:-} ]]; then
    proof_dir=$(cd -- "$1" && pwd)
    dataset=$2
    if [[ "$dataset" != dev && "$dataset" != blind ]]; then
        printf '%s\n' '数据集须为 dev 或 blind' >&2
        exit 2
    fi
fi
jar=$(cd -- "$(dirname -- "$3")" && pwd)/$(basename -- "$3")

work_dir=$(mktemp -d "${TMPDIR:-/tmp}/p1-passage-replay.XXXXXX")
output=''
cleanup_replay() {
    rm -rf -- "$work_dir"
    if [[ -n "$output" ]]; then
        rm -f -- "$output"
    fi
}
trap cleanup_replay EXIT

cd -- "$work_dir"
unzip -q "$jar" 'BOOT-INF/classes/*' 'BOOT-INF/lib/*'
classpath="$work_dir/BOOT-INF/classes:$work_dir/BOOT-INF/lib/*"
javac -cp "$classpath" -d "$work_dir" "$tool_dir/ReplayPassages.java"
if [[ -n ${draft:-} ]]; then
    java -cp "$work_dir:$classpath" bizatlas.v2.assistant.ReplayPassages --draft "$draft"
    exit
fi
output=$(mktemp "$proof_dir/.${dataset}-passages.XXXXXX")
java -cp "$work_dir:$classpath" bizatlas.v2.assistant.ReplayPassages \
    "$proof_dir/$dataset.json" "$proof_dir/sources.json" "$proof_dir/$dataset-retrieval.json" "$output" "${@:4}"
mv -- "$output" "$proof_dir/$dataset-${4:-passages}.json"
