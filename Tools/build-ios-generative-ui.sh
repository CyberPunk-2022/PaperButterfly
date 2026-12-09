#!/bin/bash
set -euo pipefail
cd "$SRCROOT"
export PATH="/opt/homebrew/bin:/usr/local/bin:$PATH"
if [ -f ios/.xcode.env ]; then source ios/.xcode.env; fi
if [ -f ios/.xcode.env.local ]; then source ios/.xcode.env.local; fi
"${NODE_BINARY:-node}" GenerativeUI/native/build.mjs "$TARGET_BUILD_DIR/$UNLOCALIZED_RESOURCES_FOLDER_PATH" --ios
