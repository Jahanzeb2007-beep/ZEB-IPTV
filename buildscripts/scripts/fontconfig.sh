#!/bin/bash -e

. ../../include/path.sh

build=_build$ndk_suffix

if [ "$1" == "build" ]; then
	true
elif [ "$1" == "clean" ]; then
	rm -rf $build
	exit 0
else
	exit 255
fi

unset CC CXX # meson wants these unset

# fontconfig >= 2.18 needs Meson >= 1.11 but the CI runner ships an older one (1.3.x).
# Install a recent Meson into a private venv and use it for this build only.
MESON_VENV="${TMPDIR:-/tmp}/meson-venv"
if [ ! -x "$MESON_VENV/bin/meson" ]; then
	python3 -m venv "$MESON_VENV"
	"$MESON_VENV/bin/pip" install --quiet --upgrade pip
	"$MESON_VENV/bin/pip" install --quiet "meson>=1.11"
fi
export PATH="$MESON_VENV/bin:$PATH"
meson --version

meson setup $build --cross-file "$prefix_dir"/crossfile.txt \
	-D{tests,doc,tools,nls}=disabled \
	-Dxml-backend=libxml2

ninja -C $build -j$cores
DESTDIR="$prefix_dir" ninja -C $build install
