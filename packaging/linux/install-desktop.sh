#!/usr/bin/env bash
set -euo pipefail

APP_DIR="$HOME/.local/share/dd65-trainer/app"
ICON_PATH="$APP_DIR/dd65-icon.png"
DESKTOP_FILE="$HOME/.local/share/applications/dd65-trainer-kmp.desktop"

mkdir -p "$HOME/.local/share/applications"
cat > "$DESKTOP_FILE" <<EOF
[Desktop Entry]
Type=Application
Name=DD-65 Trainer (KMP)
Comment=Тренажер гри на барабанах Yamaha DD-65 (Kotlin + Compose)
Exec=$APP_DIR/run.sh
Path=$APP_DIR
Icon=$ICON_PATH
Terminal=false
Categories=AudioVideo;Audio;Music;
StartupNotify=true
StartupWMClass=DD65Trainer
EOF
chmod +x "$DESKTOP_FILE"
echo "Встановлено ярлик: $DESKTOP_FILE"
