#!/bin/bash
# Drive the whole Nextcloud -> Keycloak -> face login -> Nextcloud chain without a
# webcam, so the flow can be checked from a terminal. Every run spends a real TFace
# recognition call. The frame below is a blank pixel, which only exercises the
# plumbing -- swap in a real photo to get as far as a matched user.
#
# Usage: bash scripts/test_face_login.sh
set -u

DIR=$(mktemp -d)
trap 'rm -rf "$DIR"' EXIT
JAR="$DIR/cookies.txt"
# Stands in for the "127.0.0.1 keycloak" hosts entry when it isn't set.
RESOLVE=(--resolve keycloak:8080:127.0.0.1)

echo "1. start the login at Nextcloud"
curl -sL "${RESOLVE[@]}" -c "$JAR" -b "$JAR" \
     "http://localhost:8081/index.php/apps/user_oidc/login/1" -o "$DIR/login.html"
grep -q 'id="tface-capture"' "$DIR/login.html" || { echo "   FAIL: no face capture page"; sed 's/<[^>]*>//g' "$DIR/login.html" | grep -v '^\s*$' | head -5; exit 1; }
echo "   face capture page rendered"

action=$(grep -o 'action="[^"]*login-actions/authenticate[^"]*"' "$DIR/login.html" \
         | head -1 | sed 's/action="//; s/"$//; s/&amp;/\&/g')

echo "2. submit a frame"
python3 -c "
import base64, urllib.parse
# Smallest valid JPEG -- TFace answers 400 'No face data detected.' for it.
jpeg = base64.b64decode('/9j/4AAQSkZJRgABAQEAYABgAAD/2wBDAAgGBgcGBQgHBwcJCQgKDBQNDAsLDBkSEw8UHRofHh0aHBwgJC4nICIsIxwcKDcpLDAxNDQ0Hyc5PTgyPC4zNDL/wAALCAABAAEBAREA/8QAFAABAAAAAAAAAAAAAAAAAAAACf/EABQQAQAAAAAAAAAAAAAAAAAAAAD/2gAIAQEAAD8AKp//2Q==')
print(urllib.parse.urlencode({'photo': 'data:image/jpeg;base64,' + base64.b64encode(jpeg).decode()}))
" > "$DIR/post.txt"
# No -X POST: that would force POST on the redirects back to Nextcloud too.
curl -sL "${RESOLVE[@]}" -c "$JAR" -b "$JAR" "$action" --data @"$DIR/post.txt" -o "$DIR/result.html"

user=$(grep -o 'data-user="[^"]*"' "$DIR/result.html" | head -1 | sed 's/data-user="//; s/"$//')
if [ -n "$user" ]; then
    echo "3. logged into Nextcloud as '$user'"
else
    echo "3. FAIL: not logged in. Page said:"
    grep -o 'kc-feedback-text">[^<]*' "$DIR/result.html" | head -3
    sed 's/<[^>]*>//g' "$DIR/result.html" | grep -v '^\s*$' | head -5
    exit 1
fi
