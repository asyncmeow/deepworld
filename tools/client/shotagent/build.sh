#!/bin/bash
# Builds run-client/shotagent.jar (the test client's screenshot agent; see ShotAgent.java). Needs `vanilla_client.py setup` first.
cd "$(dirname "$0")/../../.."
J=~/.gradle/caches/fabric-loom/26.4/minecraft-client.jar
LIBS=$(find run-client/libraries -name "*.jar" | tr '\n' ':')
B=$(mktemp -d)
javac -proc:none -d $B -cp "$J:$LIBS" tools/client/shotagent/ShotAgent.java && jar cfm run-client/shotagent.jar tools/client/shotagent/manifest.txt -C $B . && echo "built run-client/shotagent.jar"
rm -rf $B
