LOCAL_PATH := $(call my-dir)
FAST := -O3 -ffp-contract=fast -fvisibility=hidden -Wall -Wno-psabi

# half precision is built for the processors that have it; face.c asks before it runs that code
ifeq ($(TARGET_ARCH_ABI),arm64-v8a)
include $(CLEAR_VARS)
LOCAL_MODULE := half
LOCAL_SRC_FILES := run16.c
LOCAL_CFLAGS := $(FAST) -march=armv8.2-a+fp16
include $(BUILD_STATIC_LIBRARY)
endif

include $(CLEAR_VARS)
LOCAL_MODULE := face
LOCAL_SRC_FILES := face.c run32.c
LOCAL_CFLAGS := $(FAST)
LOCAL_LDLIBS := -lm
LOCAL_LDFLAGS := -Wl,-z,max-page-size=16384
ifeq ($(TARGET_ARCH_ABI),arm64-v8a)
LOCAL_STATIC_LIBRARIES := half
endif
include $(BUILD_SHARED_LIBRARY)

ifeq ($(TARGET_ARCH_ABI),arm64-v8a)
include $(CLEAR_VARS)
LOCAL_MODULE := dot
LOCAL_SRC_FILES := sense_sdot.c
LOCAL_CFLAGS := $(FAST) -march=armv8.2-a+dotprod
include $(BUILD_STATIC_LIBRARY)
endif

include $(CLEAR_VARS)
LOCAL_MODULE := sense
LOCAL_SRC_FILES := sense.c
LOCAL_CFLAGS := $(FAST) -fno-math-errno -fno-trapping-math -funroll-loops
LOCAL_LDLIBS := -lm
LOCAL_LDFLAGS := -Wl,-z,max-page-size=16384
ifeq ($(TARGET_ARCH_ABI),arm64-v8a)
LOCAL_STATIC_LIBRARIES := dot
endif
include $(BUILD_SHARED_LIBRARY)
