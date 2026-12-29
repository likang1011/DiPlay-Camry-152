cmake_minimum_required(VERSION 3.10)
project(pioneer_usb C)

# Camry 8.5G (i.MX6Q Cortex-A9):
# Only build pioneer_usb (IPODPlayer driver detach) and pioneer_vpn (async multi-URB pipeline).
# 128 KB lwIP and BoringSSL NEON ChaCha20 are locked in :shared (never build Camry 8 MB lwIP here).
add_library(pioneer_usb SHARED pioneer_usb.c)
add_library(pioneer_vpn SHARED pioneer_vpn.c pioneer_vpn_urb.c pioneer_vpn_urb_linux.c)
target_link_libraries(pioneer_vpn log)

if(ANDROID_ABI STREQUAL "armeabi-v7a")
    target_compile_options(pioneer_usb PRIVATE -O3 -mtune=cortex-a9 -mfpu=neon)
    target_compile_options(pioneer_vpn PRIVATE -O3 -mtune=cortex-a9 -mfpu=neon -Wno-atomic-alignment)
else()
    target_compile_options(pioneer_usb PRIVATE -O3)
    target_compile_options(pioneer_vpn PRIVATE -O3 -Wno-atomic-alignment)
endif()
