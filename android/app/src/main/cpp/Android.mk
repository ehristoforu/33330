# hev-socks5-tunnel (как в Orbot): TUN -> SOCKS5 Tor, mapdns внутри.
MY_LOCAL_PATH := $(call my-dir)

include $(MY_LOCAL_PATH)/third_party/hev-socks5-tunnel/Android.mk

LOCAL_PATH := $(MY_LOCAL_PATH)
include $(CLEAR_VARS)

LOCAL_MODULE := hev-tunnel-jni
LOCAL_SRC_FILES := hev_jni.c
LOCAL_C_INCLUDES := $(LOCAL_PATH)/third_party/hev-socks5-tunnel/src $(LOCAL_PATH)/third_party/hev-socks5-tunnel/src/misc $(LOCAL_PATH)/third_party/hev-socks5-tunnel/src/core/include
LOCAL_SHARED_LIBRARIES := hev-socks5-tunnel
LOCAL_LDLIBS := -llog
LOCAL_LDFLAGS += -Wl,-z,max-page-size=16384
LOCAL_LDFLAGS += -Wl,-z,common-page-size=16384
LOCAL_LDFLAGS += -Wl,--gc-sections -s

include $(BUILD_SHARED_LIBRARY)

# Desync: локальный SOCKS5 с правилами обработки трафика.
include $(CLEAR_VARS)
LOCAL_PATH := $(MY_LOCAL_PATH)
LOCAL_MODULE := desync
LOCAL_SRC_FILES := $(patsubst $(LOCAL_PATH)/%,%,$(filter-out $(LOCAL_PATH)/desync/win_service.c,$(wildcard $(LOCAL_PATH)/desync/*.c))) desync_jni.c
LOCAL_C_INCLUDES := $(LOCAL_PATH)/desync
LOCAL_CFLAGS += -std=c99 -O2 -Wno-unused-parameter -DANDROID_APP
LOCAL_LDLIBS := -llog -ldl
LOCAL_LDFLAGS += -Wl,--wrap=daemon -Wl,-z,max-page-size=16384

include $(BUILD_SHARED_LIBRARY)
