#!/bin/sh
# Installs the portable SQLab for the current user, on any Linux distro, without root:
# copies it to ~/.local/share/sqlab, adds a menu entry and a `sqlab` command.
# Uninstall: ./install.sh --uninstall
set -e

data="${XDG_DATA_HOME:-$HOME/.local/share}"
dest="$data/sqlab"
entry="$data/applications/sqlab.desktop"
link="$HOME/.local/bin/sqlab"

if [ "$1" = "--uninstall" ]; then
    rm -rf "$dest" "$entry" "$link"
    echo "SQLab removed."
    exit 0
fi

here=$(cd "$(dirname "$0")" && pwd)
if [ ! -x "$here/bin/SQLab" ]; then
    echo "Run this from the unpacked SQLab folder (it has bin/ and lib/)." >&2
    exit 1
fi

if [ "$here" != "$dest" ]; then
    rm -rf "$dest"
    mkdir -p "$dest"
    cp -R "$here/bin" "$here/lib" "$dest/"
fi
mkdir -p "$data/applications" "$HOME/.local/bin"
ln -sf "$dest/bin/SQLab" "$link"

icon=$(ls "$dest"/lib/*.png 2>/dev/null | head -n 1)
cat > "$entry" <<EOF
[Desktop Entry]
Type=Application
Name=SQLab
Comment=Offline Oracle SQL and PL/SQL workbench
Exec="$dest/bin/SQLab"
Icon=${icon:-sqlab}
Categories=Development;Database;Education;
Terminal=false
EOF
command -v update-desktop-database >/dev/null 2>&1 && update-desktop-database "$data/applications" || true

echo "SQLab installed. Open it from the applications menu, or run: sqlab"
