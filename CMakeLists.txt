cmake_minimum_required(VERSION 3.21)
project(zoneblade VERSION 0.2.0 LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_AUTOMOC ON)
set(CMAKE_AUTORCC ON)
if(NOT CMAKE_BUILD_TYPE AND NOT CMAKE_CONFIGURATION_TYPES)
  set(CMAKE_BUILD_TYPE Release)
endif()

option(ZONEBLADE_BUILD_TESTS "Build the test suite" ON)

# src/ does not use QtDBus; require it on Linux desktops and link it only when
# the kit provides it.
set(zoneblade_qt_components Core Gui Network Qml Quick QuickControls2)
if(UNIX AND NOT APPLE)
  list(APPEND zoneblade_qt_components DBus)
  # Linux always ships the embedded human check, so WebEngine must never be
  # silently skipped (as happened when the CI Qt kit lacked its modules).
  list(APPEND zoneblade_qt_components WebEngineQuick)
endif()
if(ZONEBLADE_BUILD_TESTS)
  list(APPEND zoneblade_qt_components Test)
endif()
find_package(Qt6 REQUIRED COMPONENTS ${zoneblade_qt_components})
if(APPLE)
  find_package(Qt6 QUIET COMPONENTS WebEngineQuick)
endif()

# Everything but main.cpp, shared by the app and the tests, so each source
# compiles once and a new file in src/ needs no line here.
file(GLOB zoneblade_sources CONFIGURE_DEPENDS src/*.cpp src/*.h)
list(REMOVE_ITEM zoneblade_sources ${CMAKE_SOURCE_DIR}/src/main.cpp)
if(WIN32)
  # The human check opens a native WebView2 window; WebView2 is part of Windows
  # 10/11 (Edge), so Windows builds do not need Qt WebEngine.
  list(APPEND zoneblade_sources src/windows/humancheck_windows.cpp)
endif()
add_library(zoneblade_core STATIC ${zoneblade_sources})
target_include_directories(zoneblade_core PUBLIC src)
set(ZONEBLADE_BUILD_VERSION "${PROJECT_VERSION}" CACHE STRING "Version compiled into the app")
target_compile_definitions(zoneblade_core PUBLIC ZONEBLADE_VERSION="${ZONEBLADE_BUILD_VERSION}")
if(WIN32)
  target_include_directories(zoneblade_core SYSTEM PRIVATE
    third_party/webview third_party/webview2)
  if(NOT MSVC)
    target_include_directories(zoneblade_core SYSTEM PRIVATE third_party/webview2/mingw-compat)
  endif()
  target_compile_definitions(zoneblade_core PUBLIC ZONEBLADE_HAVE_WEBVIEW2=1)
endif()
target_link_libraries(zoneblade_core PUBLIC
  Qt6::Core Qt6::Gui Qt6::Network Qt6::Qml Qt6::Quick Qt6::QuickControls2)
if(TARGET Qt6::DBus)
  target_link_libraries(zoneblade_core PUBLIC Qt6::DBus)
endif()
if(WIN32)
  # SystemProxy uses InternetSetOptionW() from wininet; the WebView2 human
  # check uses the Win32/COM libraries below.
  target_link_libraries(zoneblade_core PUBLIC
    dwmapi wininet ole32 oleaut32 advapi32 shell32 shlwapi user32 version gdi32 ws2_32 iphlpapi)
endif()
if(MSVC)
  # The sources are UTF-8; without this MSVC reads them in the system code page.
  target_compile_options(zoneblade_core PUBLIC /utf-8)
else()
  target_compile_options(zoneblade_core PUBLIC -Wall -Wextra)
endif()
if(Qt6WebEngineQuick_FOUND)
  target_compile_definitions(zoneblade_core PUBLIC ZONEBLADE_HAVE_WEBENGINE=1)
endif()

# Windows gets an icon and version resource in the exe; choose the GUI
# subsystem so launching it does not open a console window.
set(zoneblade_platform_sources)
if(WIN32)
  enable_language(RC)
  set(ZONEBLADE_WINDOWS_ICON "${CMAKE_CURRENT_SOURCE_DIR}/packaging/windows/zoneblade.ico")
  configure_file(packaging/windows/zoneblade.rc.in "${CMAKE_CURRENT_BINARY_DIR}/zoneblade.rc" @ONLY)
  list(APPEND zoneblade_platform_sources "${CMAKE_CURRENT_BINARY_DIR}/zoneblade.rc")
endif()

add_executable(zoneblade src/main.cpp src/resources.qrc ${zoneblade_platform_sources})
target_link_libraries(zoneblade PRIVATE zoneblade_core)
if(WIN32)
  set_target_properties(zoneblade PROPERTIES WIN32_EXECUTABLE TRUE)
endif()
if(Qt6WebEngineQuick_FOUND)
  target_link_libraries(zoneblade PRIVATE Qt6::WebEngineQuick)
endif()

# The tests load the real Main.qml, so they carry the resources too.
if(ZONEBLADE_BUILD_TESTS)
  enable_testing()
  add_executable(zoneblade_tests tests/zoneblade_tests.cpp src/resources.qrc)
  target_link_libraries(zoneblade_tests PRIVATE zoneblade_core Qt6::Test)
  add_test(NAME zoneblade_tests COMMAND zoneblade_tests)
  set_tests_properties(zoneblade_tests PROPERTIES ENVIRONMENT QT_QPA_PLATFORM=offscreen)
endif()

# `cmake --install build --prefix ~/.local` puts the app in the launcher
# before it is packaged; a package installs the same files under /usr.
include(GNUInstallDirs)
install(TARGETS zoneblade RUNTIME DESTINATION ${CMAKE_INSTALL_BINDIR})
if(NOT WIN32)
  install(FILES share/zoneblade.desktop DESTINATION ${CMAKE_INSTALL_DATADIR}/applications)
  install(FILES share/zoneblade.svg DESTINATION ${CMAKE_INSTALL_DATADIR}/icons/hicolor/scalable/apps)
endif()
install(FILES LICENSE DESTINATION ${CMAKE_INSTALL_DATADIR}/licenses/zoneblade)
