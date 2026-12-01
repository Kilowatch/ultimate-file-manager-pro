#include <jni.h>
#include <android/bitmap.h>
#include <android/log.h>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <cmath>
#include <algorithm>
#include <unistd.h>
#include <sys/stat.h>

#include "libraw/libraw.h"

#define LOG_TAG "LibRawJNI"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

/**
 * LibRaw datastream backed by a duplicated POSIX file descriptor (e.g. Android SAF ParcelFileDescriptor).
 * Avoids copying 50 MB+ RAW/DNG files into app cache.
 */
class FdLibRawDatastream : public LibRaw_abstract_datastream {
public:
    explicit FdLibRawDatastream(int fd) : file_(nullptr), fileSize_(0) {
        if (fd < 0) return;
        int dupFd = dup(fd);
        if (dupFd < 0) return;
        struct stat st {};
        if (fstat(dupFd, &st) == 0 && st.st_size >= 0) {
            fileSize_ = static_cast<INT64>(st.st_size);
        }
        // Reset offset to start of file on duplicated fd
        lseek(dupFd, 0, SEEK_SET);
        file_ = fdopen(dupFd, "rb");
        if (!file_) {
            close(dupFd);
        }
    }

    ~FdLibRawDatastream() override {
        if (file_) {
            fclose(file_);
            file_ = nullptr;
        }
    }

    int valid() override { return file_ != nullptr ? 1 : 0; }

    int read(void* ptr, size_t sz, size_t nmemb) override {
        if (!file_) return 0;
        return static_cast<int>(fread(ptr, sz, nmemb, file_));
    }

    int seek(INT64 o, int whence) override {
        if (!file_) return -1;
        return fseeko(file_, static_cast<off_t>(o), whence);
    }

    INT64 tell() override {
        if (!file_) return -1;
        return static_cast<INT64>(ftello(file_));
    }

    INT64 size() override { return fileSize_; }

    int get_char() override {
        if (!file_) return EOF;
        return fgetc(file_);
    }

    char* gets(char* s, int n) override {
        if (!file_) return nullptr;
        return fgets(s, n, file_);
    }

    int scanf_one(const char* fmt, void* val) override {
        if (!file_) return 0;
        return fscanf(file_, fmt, val);
    }

    int eof() override {
        if (!file_) return 1;
        return feof(file_);
    }

private:
    FILE* file_;
    INT64 fileSize_;
};

int openRawSource(JNIEnv* env, LibRaw& raw, jstring jPath, jint fd, FdLibRawDatastream*& outStream) {
    outStream = nullptr;
    if (jPath != nullptr) {
        const char* cPath = env->GetStringUTFChars(jPath, nullptr);
        if (!cPath) return LIBRAW_FILE_UNSUPPORTED;
        int ret = raw.open_file(cPath);
        env->ReleaseStringUTFChars(jPath, cPath);
        return ret;
    }
    if (fd >= 0) {
        outStream = new FdLibRawDatastream(static_cast<int>(fd));
        if (!outStream->valid()) {
            delete outStream;
            outStream = nullptr;
            return LIBRAW_IO_ERROR;
        }
        return raw.open_datastream(outStream);
    }
    return LIBRAW_FILE_UNSUPPORTED;
}

jobject createAndroidBitmap(JNIEnv* env, int width, int height) {
    jclass bitmapClass = env->FindClass("android/graphics/Bitmap");
    if (!bitmapClass) {
        if (env->ExceptionCheck()) env->ExceptionClear();
        return nullptr;
    }
    jclass configClass = env->FindClass("android/graphics/Bitmap$Config");
    if (!configClass) {
        if (env->ExceptionCheck()) env->ExceptionClear();
        env->DeleteLocalRef(bitmapClass);
        return nullptr;
    }
    jfieldID argb8888Field = env->GetStaticFieldID(configClass, "ARGB_8888", "Landroid/graphics/Bitmap$Config;");
    if (!argb8888Field) {
        if (env->ExceptionCheck()) env->ExceptionClear();
        env->DeleteLocalRef(configClass);
        env->DeleteLocalRef(bitmapClass);
        return nullptr;
    }
    jobject config = env->GetStaticObjectField(configClass, argb8888Field);
    env->DeleteLocalRef(configClass);
    if (!config || env->ExceptionCheck()) {
        if (env->ExceptionCheck()) env->ExceptionClear();
        if (config) env->DeleteLocalRef(config);
        env->DeleteLocalRef(bitmapClass);
        return nullptr;
    }
    jmethodID createMethod = env->GetStaticMethodID(
        bitmapClass,
        "createBitmap",
        "(IILandroid/graphics/Bitmap$Config;)Landroid/graphics/Bitmap;"
    );
    if (!createMethod) {
        if (env->ExceptionCheck()) env->ExceptionClear();
        env->DeleteLocalRef(config);
        env->DeleteLocalRef(bitmapClass);
        return nullptr;
    }
    jobject bitmap = env->CallStaticObjectMethod(bitmapClass, createMethod, width, height, config);
    env->DeleteLocalRef(config);
    env->DeleteLocalRef(bitmapClass);
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        if (bitmap) env->DeleteLocalRef(bitmap);
        return nullptr;
    }
    return bitmap;
}

/**
 * Converts an 8-bit RGB (3-channel) or grayscale (1-channel) LibRaw processed image
 * into an Android ARGB_8888 Bitmap, downscaling proportionally if max(w, h) > maxDim.
 */
jobject processedImageToBitmap(JNIEnv* env, const libraw_processed_image_t* img, int maxDim) {
    if (!img || img->type != LIBRAW_IMAGE_BITMAP || img->width == 0 || img->height == 0) {
        return nullptr;
    }
    if (img->bits != 8 || (img->colors != 3 && img->colors != 1)) {
        return nullptr;
    }

    const int srcW = static_cast<int>(img->width);
    const int srcH = static_cast<int>(img->height);
    int dstW = srcW;
    int dstH = srcH;

    if (maxDim > 0 && (srcW > maxDim || srcH > maxDim)) {
        double scale = std::max(static_cast<double>(srcW) / maxDim, static_cast<double>(srcH) / maxDim);
        dstW = std::max(1, static_cast<int>(std::round(srcW / scale)));
        dstH = std::max(1, static_cast<int>(std::round(srcH / scale)));
    }

    jobject bitmap = createAndroidBitmap(env, dstW, dstH);
    if (!bitmap) return nullptr;

    AndroidBitmapInfo info {};
    if (AndroidBitmap_getInfo(env, bitmap, &info) != ANDROID_BITMAP_RESULT_SUCCESS) {
        return nullptr;
    }

    void* pixelsPtr = nullptr;
    if (AndroidBitmap_lockPixels(env, bitmap, &pixelsPtr) != ANDROID_BITMAP_RESULT_SUCCESS || !pixelsPtr) {
        return nullptr;
    }

    const unsigned char* src = img->data;
    const int colors = img->colors;
    const size_t srcSize = img->data_size;

    for (int y = 0; y < dstH; ++y) {
        auto* dstRow = reinterpret_cast<uint32_t*>(
            reinterpret_cast<uint8_t*>(pixelsPtr) + static_cast<size_t>(y) * info.stride
        );
        const int srcY = (dstH == srcH) ? y : std::min(srcH - 1, static_cast<int>((static_cast<int64_t>(y) * srcH) / dstH));
        for (int x = 0; x < dstW; ++x) {
            const int srcX = (dstW == srcW) ? x : std::min(srcW - 1, static_cast<int>((static_cast<int64_t>(x) * srcW) / dstW));
            const size_t idx = (static_cast<size_t>(srcY) * srcW + srcX) * colors;
            if (idx + colors > srcSize) {
                dstRow[x] = 0xFF000000u;
                continue;
            }
            if (colors == 3) {
                const uint32_t r = src[idx];
                const uint32_t g = src[idx + 1];
                const uint32_t b = src[idx + 2];
                // Android ARGB_8888 in little-endian memory is R, G, B, A bytes -> 0xAABBGGRR
                dstRow[x] = (0xFFu << 24) | (b << 16) | (g << 8) | r;
            } else {
                const uint32_t v = src[idx];
                dstRow[x] = (0xFFu << 24) | (v << 16) | (v << 8) | v;
            }
        }
    }

    AndroidBitmap_unlockPixels(env, bitmap);
    return bitmap;
}

} // namespace

extern "C" {

JNIEXPORT jbyteArray JNICALL
Java_za_kilowatch_ultimatefilemanager_viewer_DngNativeDecoder_nativeExtractThumbJpeg(
    JNIEnv* env,
    jobject /* thiz */,
    jstring jPath,
    jint fd
) {
    LibRaw raw;
    FdLibRawDatastream* stream = nullptr;
    int ret = openRawSource(env, raw, jPath, fd, stream);
    if (ret != LIBRAW_SUCCESS) {
        delete stream;
        return nullptr;
    }

    ret = raw.unpack_thumb();
    if (ret != LIBRAW_SUCCESS) {
        raw.recycle();
        delete stream;
        return nullptr;
    }

    int err = 0;
    libraw_processed_image_t* thumb = raw.dcraw_make_mem_thumb(&err);
    jbyteArray result = nullptr;
    if (thumb && err == 0 && thumb->type == LIBRAW_IMAGE_JPEG && thumb->data_size > 0) {
        result = env->NewByteArray(static_cast<jsize>(thumb->data_size));
        if (env->ExceptionCheck()) {
            env->ExceptionClear();
            if (result) env->DeleteLocalRef(result);
            result = nullptr;
        } else if (result) {
            env->SetByteArrayRegion(
                result,
                0,
                static_cast<jsize>(thumb->data_size),
                reinterpret_cast<const jbyte*>(thumb->data)
            );
            if (env->ExceptionCheck()) {
                env->ExceptionClear();
                env->DeleteLocalRef(result);
                result = nullptr;
            }
        }
    }

    if (thumb) LibRaw::dcraw_clear_mem(thumb);
    raw.recycle();
    delete stream;
    return result;
}

JNIEXPORT jobject JNICALL
Java_za_kilowatch_ultimatefilemanager_viewer_DngNativeDecoder_nativeDecodeThumbBitmap(
    JNIEnv* env,
    jobject /* thiz */,
    jstring jPath,
    jint fd,
    jint maxDim
) {
    LibRaw raw;
    FdLibRawDatastream* stream = nullptr;
    int ret = openRawSource(env, raw, jPath, fd, stream);
    if (ret != LIBRAW_SUCCESS) {
        delete stream;
        return nullptr;
    }

    ret = raw.unpack_thumb();
    if (ret != LIBRAW_SUCCESS) {
        raw.recycle();
        delete stream;
        return nullptr;
    }

    int err = 0;
    libraw_processed_image_t* thumb = raw.dcraw_make_mem_thumb(&err);
    jobject bitmap = nullptr;
    if (thumb && err == 0 && thumb->type == LIBRAW_IMAGE_BITMAP) {
        bitmap = processedImageToBitmap(env, thumb, static_cast<int>(maxDim));
    }

    if (thumb) LibRaw::dcraw_clear_mem(thumb);
    raw.recycle();
    delete stream;
    return bitmap;
}

JNIEXPORT jobject JNICALL
Java_za_kilowatch_ultimatefilemanager_viewer_DngNativeDecoder_nativeDecodeFull(
    JNIEnv* env,
    jobject /* thiz */,
    jstring jPath,
    jint fd,
    jint maxDim,
    jboolean halfSize
) {
    LibRaw raw;
    raw.imgdata.params.use_camera_wb = 1;
    raw.imgdata.params.use_auto_wb = 0;
    raw.imgdata.params.output_bps = 8;
    raw.imgdata.params.output_color = 1; // sRGB
    raw.imgdata.params.half_size = halfSize ? 1 : 0;
    raw.imgdata.params.no_auto_bright = 0;

    FdLibRawDatastream* stream = nullptr;
    int ret = openRawSource(env, raw, jPath, fd, stream);
    if (ret != LIBRAW_SUCCESS) {
        delete stream;
        return nullptr;
    }

    // Auto-enable half_size if full sensor is well above requested maxDim to save RAM & time
    const int iW = raw.imgdata.sizes.iwidth;
    const int iH = raw.imgdata.sizes.iheight;
    if (!halfSize && maxDim > 0 && std::max(iW, iH) >= maxDim * 2) {
        raw.imgdata.params.half_size = 1;
    }

    ret = raw.unpack();
    if (ret != LIBRAW_SUCCESS) {
        LOGE("LibRaw unpack failed: %s", libraw_strerror(ret));
        raw.recycle();
        delete stream;
        return nullptr;
    }

    ret = raw.dcraw_process();
    if (ret != LIBRAW_SUCCESS) {
        LOGE("LibRaw dcraw_process failed: %s", libraw_strerror(ret));
        raw.recycle();
        delete stream;
        return nullptr;
    }

    int err = 0;
    libraw_processed_image_t* img = raw.dcraw_make_mem_image(&err);
    jobject bitmap = nullptr;
    if (img && err == 0) {
        bitmap = processedImageToBitmap(env, img, static_cast<int>(maxDim));
    } else {
        LOGE("LibRaw dcraw_make_mem_image failed: %d", err);
    }

    if (img) LibRaw::dcraw_clear_mem(img);
    raw.recycle();
    delete stream;
    return bitmap;
}

JNIEXPORT jintArray JNICALL
Java_za_kilowatch_ultimatefilemanager_viewer_DngNativeDecoder_nativeGetDimensions(
    JNIEnv* env,
    jobject /* thiz */,
    jstring jPath,
    jint fd
) {
    LibRaw raw;
    FdLibRawDatastream* stream = nullptr;
    int ret = openRawSource(env, raw, jPath, fd, stream);
    if (ret != LIBRAW_SUCCESS) {
        delete stream;
        return nullptr;
    }

    jint dims[5] = {
        static_cast<jint>(raw.imgdata.sizes.raw_width),
        static_cast<jint>(raw.imgdata.sizes.raw_height),
        static_cast<jint>(raw.imgdata.sizes.iwidth),
        static_cast<jint>(raw.imgdata.sizes.iheight),
        static_cast<jint>(raw.imgdata.sizes.flip)
    };

    raw.recycle();
    delete stream;

    jintArray out = env->NewIntArray(5);
    if (out) {
        env->SetIntArrayRegion(out, 0, 5, dims);
    }
    return out;
}

} // extern "C"
