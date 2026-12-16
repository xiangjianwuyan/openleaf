LOCAL_PATH := $(call my-dir)
include $(CLEAR_VARS)
LOCAL_MODULE := openleafvenera
LOCAL_SRC_FILES := sandbox.c quickjs/quickjs.c quickjs/libregexp.c quickjs/libunicode.c quickjs/cutils.c quickjs/dtoa.c
LOCAL_CFLAGS := -std=gnu11 -D_GNU_SOURCE -DCONFIG_VERSION=\"2025-09-13\" -fvisibility=hidden
LOCAL_LDLIBS := -lm
include $(BUILD_SHARED_LIBRARY)
