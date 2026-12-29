# Cross-compile zoneblade from Linux (or any non-Windows host) to 64-bit Windows
# with MinGW-w64. Use together with a Qt 6 Windows MinGW kit:
#
#   cmake -S . -B build/windows \
#     -DCMAKE_TOOLCHAIN_FILE=packaging/windows/toolchain-mingw64.cmake \
#     -DCMAKE_PREFIX_PATH=/path/to/Qt/6.8.3/mingw_64 \
#     -DQT_HOST_PATH=/usr
#
# bin/build-windows wraps all of this. Override the compiler prefix with
# -DZONEBLADE_MINGW_PREFIX=... (default x86_64-w64-mingw32) when the toolchain
# is installed under another name.

set(CMAKE_SYSTEM_NAME Windows)
set(CMAKE_SYSTEM_PROCESSOR x86_64)

if(NOT ZONEBLADE_MINGW_PREFIX)
  set(ZONEBLADE_MINGW_PREFIX "x86_64-w64-mingw32")
endif()

set(CMAKE_C_COMPILER "${ZONEBLADE_MINGW_PREFIX}-gcc")
set(CMAKE_CXX_COMPILER "${ZONEBLADE_MINGW_PREFIX}-g++")
set(CMAKE_RC_COMPILER "${ZONEBLADE_MINGW_PREFIX}-windres")

# Let find_package() see the Qt Windows kit given in CMAKE_PREFIX_PATH while
# host tools (moc, rcc) come from QT_HOST_PATH.
set(CMAKE_FIND_ROOT_PATH_MODE_PROGRAM NEVER)
set(CMAKE_FIND_ROOT_PATH_MODE_LIBRARY BOTH)
set(CMAKE_FIND_ROOT_PATH_MODE_INCLUDE BOTH)
set(CMAKE_FIND_ROOT_PATH_MODE_PACKAGE BOTH)
