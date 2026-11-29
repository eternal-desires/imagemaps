#!/bin/bash
# usage: build.sh <logname> [gradle args...]
cd "$(dirname "$0")"
export JAVA_HOME="$HOME/.gradle/jdks/jdk-21.0.13+9"
log=$1; shift
"$HOME"/.gradle/wrapper/dists/gradle-9.5.1-bin/*/gradle-9.5.1/bin/gradle "${@:-compileJava}" --console=plain -q > "$log" 2>&1
echo "exit=$?"
