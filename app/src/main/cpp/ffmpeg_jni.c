#include <jni.h>
#include <android/bitmap.h>
#include <android/log.h>
#include <libavcodec/avcodec.h>
#include <libavcodec/jni.h>
#include <libavformat/avformat.h>
#include <libavfilter/avfilter.h>
#include <libavfilter/buffersink.h>
#include <libavfilter/buffersrc.h>
#include <libswscale/swscale.h>
#include <libswresample/swresample.h>
#include <libavutil/audio_fifo.h>
#include <libavutil/channel_layout.h>
#include <libavutil/opt.h>
#include <libavutil/imgutils.h>
#include <libavutil/log.h>
#include <math.h>
#include <string.h>
#include <lame.h>
#include <rnnoise.h>

#define LOG_TAG "FFmpegThumbnail"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)
#define LOGD(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)

static void ffmpeg_log_callback(void *ptr, int level, const char *fmt, va_list vl) {
    if (level > AV_LOG_WARNING) return; // Only log warnings and errors to prevent log flooding
    int android_level = ANDROID_LOG_DEFAULT;
    if (level <= AV_LOG_ERROR) android_level = ANDROID_LOG_ERROR;
    else if (level <= AV_LOG_WARNING) android_level = ANDROID_LOG_WARN;
    else if (level <= AV_LOG_INFO) android_level = ANDROID_LOG_INFO;
    else android_level = ANDROID_LOG_DEBUG;
    __android_log_vprint(android_level, "FFmpegNative", fmt, vl);
}

/**
 * Reusable JNI progress & cooperative cancellation bridge for long-running
 * native FFmpeg/LAME/RNNoise operations.
 */
typedef struct {
    JNIEnv *env;
    jobject callback;
    jmethodID on_progress_mid;
    jmethodID is_cancelled_mid;
    int last_pct;
} NativeProgressBridge;

static void native_bridge_init(NativeProgressBridge *b, JNIEnv *env, jobject callback) {
    b->env = env;
    b->callback = callback;
    b->on_progress_mid = NULL;
    b->is_cancelled_mid = NULL;
    b->last_pct = -1;
    if (callback != NULL) {
        jclass cls = (*env)->GetObjectClass(env, callback);
        if (cls != NULL) {
            b->on_progress_mid = (*env)->GetMethodID(env, cls, "onProgress", "(I)V");
            b->is_cancelled_mid = (*env)->GetMethodID(env, cls, "isCancelled", "()Z");
            (*env)->DeleteLocalRef(env, cls);
            if ((*env)->ExceptionCheck(env)) {
                (*env)->ExceptionClear(env);
                b->on_progress_mid = NULL;
                b->is_cancelled_mid = NULL;
            }
        }
    }
}

static int native_bridge_is_cancelled(NativeProgressBridge *b) {
    if (!b || !b->callback || !b->is_cancelled_mid) return 0;
    jboolean cancelled = (*b->env)->CallBooleanMethod(b->env, b->callback, b->is_cancelled_mid);
    if ((*b->env)->ExceptionCheck(b->env)) {
        (*b->env)->ExceptionClear(b->env);
        return 1;
    }
    return cancelled ? 1 : 0;
}

static void native_bridge_report_progress(NativeProgressBridge *b, int pct) {
    if (!b || !b->callback || !b->on_progress_mid) return;
    if (pct < 0) pct = 0;
    if (pct > 100) pct = 100;
    if (pct == b->last_pct) return;
    b->last_pct = pct;
    (*b->env)->CallVoidMethod(b->env, b->callback, b->on_progress_mid, (jint)pct);
    if ((*b->env)->ExceptionCheck(b->env)) {
        (*b->env)->ExceptionClear(b->env);
    }
}

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *reserved) {
    av_jni_set_java_vm(vm, NULL);
    av_log_set_callback(ffmpeg_log_callback);
    av_log_set_level(AV_LOG_WARNING);
    avformat_network_init();
    return JNI_VERSION_1_6;
}

static void process_bitmap_pixels(AndroidBitmapInfo *bmp_info, void *bmp_pixels, jboolean *is_black) {
    uint32_t *pixels = (uint32_t *)bmp_pixels;
    int w = bmp_info->width;
    int h = bmp_info->height;
    int sample_indices[] = {
        (h / 2) * w + (w / 2),
        (h / 4) * w + (w / 4),
        (3 * h / 4) * w + (3 * w / 4),
        (h / 4) * w + (3 * w / 4),
        (3 * h / 4) * w + (w / 4)
    };
    int sum_val = 0;
    *is_black = JNI_TRUE;

    for (int i = 0; i < 5; i++) {
        uint32_t pixel = pixels[sample_indices[i]];
        if (bmp_info->format == ANDROID_BITMAP_FORMAT_RGBA_8888) {
            uint8_t r = pixel & 0xFF;
            uint8_t g = (pixel >> 8) & 0xFF;
            uint8_t b = (pixel >> 16) & 0xFF;
            sum_val += r + g + b;
            if (r > 90 || g > 90 || b > 90) {
                *is_black = JNI_FALSE;
            }
        } else {
            uint16_t pix16 = ((uint16_t *)bmp_pixels)[sample_indices[i]];
            uint8_t r = (pix16 >> 11) & 0x1F;
            uint8_t g = (pix16 >> 5) & 0x3F;
            uint8_t b = pix16 & 0x1F;
            // Normalize to 255
            sum_val += (r * 255 / 31) + (g * 255 / 63) + (b * 255 / 31);
            if (r > 11 || g > 22 || b > 11) {
                *is_black = JNI_FALSE;
            }
        }
    }

    // Calculate average channel value (out of 255)
    float avg_brightness = sum_val / 15.0f;
    if (avg_brightness < 100.0f) {
        float gain = 1.0f + (100.0f - avg_brightness) / 100.0f * 1.0f; // Max 2.0x gain
        __android_log_print(ANDROID_LOG_INFO, "FFmpegThumbnail", "Low average brightness (%.1f). Applying exposure gain: %.2fx", avg_brightness, gain);
        if (bmp_info->format == ANDROID_BITMAP_FORMAT_RGBA_8888) {
            for (int i = 0; i < w * h; i++) {
                uint32_t pixel = pixels[i];
                int r = (int)((pixel & 0xFF) * gain);
                int g = (int)(((pixel >> 8) & 0xFF) * gain);
                int b = (int)(((pixel >> 16) & 0xFF) * gain);
                if (r > 255) r = 255;
                if (g > 255) g = 255;
                if (b > 255) b = 255;
                pixels[i] = (pixel & 0xFF000000) | r | (g << 8) | (b << 16);
            }
        } else {
            uint16_t *pixels16 = (uint16_t *)bmp_pixels;
            for (int i = 0; i < w * h; i++) {
                uint16_t pix16 = pixels16[i];
                int r = (int)(((pix16 >> 11) & 0x1F) * gain);
                int g = (int)(((pix16 >> 5) & 0x3F) * gain);
                int b = (int)((pix16 & 0x1F) * gain);
                if (r > 31) r = 31;
                if (g > 63) g = 63;
                if (b > 31) b = 31;
                pixels16[i] = (r << 11) | (g << 5) | b;
            }
        }
    }

    // Force alpha channel to 255 for RGBA if it's 0 (transparent)
    if (bmp_info->format == ANDROID_BITMAP_FORMAT_RGBA_8888) {
        for (int i = 0; i < w * h; i++) {
            pixels[i] |= 0xFF000000;
        }
    }
}

JNIEXPORT jboolean JNICALL
Java_za_kilowatch_ultimatefilemanager_media_FFmpegThumbnailHelper_extractFrame(
        JNIEnv *env, jobject thiz, jstring video_path, jint time_percent, jobject bitmap) {

    av_log_set_callback(ffmpeg_log_callback);
    av_log_set_level(AV_LOG_WARNING);

    const char *path = (*env)->GetStringUTFChars(env, video_path, NULL);
    if (!path) {
        return JNI_FALSE;
    }

    // Get bitmap info
    AndroidBitmapInfo bmp_info;
    void *bmp_pixels = NULL;
    if (AndroidBitmap_getInfo(env, bitmap, &bmp_info) < 0) {
        LOGE("AndroidBitmap_getInfo failed");
        (*env)->ReleaseStringUTFChars(env, video_path, path);
        return JNI_FALSE;
    }

    if (bmp_info.format != ANDROID_BITMAP_FORMAT_RGBA_8888 && bmp_info.format != ANDROID_BITMAP_FORMAT_RGB_565) {
        LOGE("Unsupported bitmap format (must be RGBA_8888 or RGB_565)");
        (*env)->ReleaseStringUTFChars(env, video_path, path);
        return JNI_FALSE;
    }

    // Open video
    AVFormatContext *format_ctx = NULL;
    if (avformat_open_input(&format_ctx, path, NULL, NULL) != 0) {
        LOGE("avformat_open_input failed for %s", path);
        (*env)->ReleaseStringUTFChars(env, video_path, path);
        return JNI_FALSE;
    }

    (*env)->ReleaseStringUTFChars(env, video_path, path);

    if (avformat_find_stream_info(format_ctx, NULL) < 0) {
        LOGE("avformat_find_stream_info failed");
        avformat_close_input(&format_ctx);
        return JNI_FALSE;
    }

    // Find video stream
    int video_stream_idx = -1;
    const AVCodec *codec = NULL;
    video_stream_idx = av_find_best_stream(format_ctx, AVMEDIA_TYPE_VIDEO, -1, -1, &codec, 0);
    if (video_stream_idx < 0 || !codec) {
        LOGE("No video stream found");
        avformat_close_input(&format_ctx);
        return JNI_FALSE;
    }

    AVCodecContext *codec_ctx = avcodec_alloc_context3(codec);
    if (!codec_ctx) {
        LOGE("avcodec_alloc_context3 failed");
        avformat_close_input(&format_ctx);
        return JNI_FALSE;
    }

    if (avcodec_parameters_to_context(codec_ctx, format_ctx->streams[video_stream_idx]->codecpar) < 0) {
        LOGE("avcodec_parameters_to_context failed");
        avcodec_free_context(&codec_ctx);
        avformat_close_input(&format_ctx);
        return JNI_FALSE;
    }

    // Single-thread decoding is fine and uses less memory
    codec_ctx->thread_count = 1;

    if (avcodec_open2(codec_ctx, codec, NULL) < 0) {
        LOGE("avcodec_open2 failed");
        avcodec_free_context(&codec_ctx);
        avformat_close_input(&format_ctx);
        return JNI_FALSE;
    }

    // Seek to the requested percentage of the video duration
    AVStream *stream = format_ctx->streams[video_stream_idx];
    if (format_ctx->duration > 0 && time_percent > 0) {
        int64_t target_ts = format_ctx->duration * time_percent / 100;
        // Rescale target timestamp from AV_TIME_BASE to the stream's timebase
        int64_t seek_target = av_rescale_q(target_ts, AV_TIME_BASE_Q, stream->time_base);
        if (av_seek_frame(format_ctx, video_stream_idx, seek_target, AVSEEK_FLAG_BACKWARD) < 0) {
            LOGD("Seek failed, decoding from the beginning");
        } else {
            avcodec_flush_buffers(codec_ctx);
        }
    } else if (time_percent > 0 && format_ctx->pb) {
        // Skip byte seeking for Matroska/WebM because it causes EBML parser alignment and decoding errors
        if (strstr(format_ctx->iformat->name, "matroska") == NULL && 
            strstr(format_ctx->iformat->name, "webm") == NULL) {
            int64_t file_size = avio_size(format_ctx->pb);
            if (file_size > 0) {
                int64_t target_byte = file_size * time_percent / 100;
                LOGD("Duration unknown. Attempting byte-based seek to %lld (file size: %lld)", (long long)target_byte, (long long)file_size);
                if (av_seek_frame(format_ctx, -1, target_byte, AVSEEK_FLAG_BYTE) < 0) {
                    LOGD("Byte-based seek failed, decoding from the beginning");
                } else {
                    avcodec_flush_buffers(codec_ctx);
                }
            }
        } else {
            LOGD("Matroska/WebM format with unknown duration. Decoding sequentially from the beginning to avoid EBML parser errors.");
        }
    }

    AVPacket *packet = av_packet_alloc();
    AVFrame *frame = av_frame_alloc();
    jboolean success = JNI_FALSE;

    int max_frames_to_read = 300; // safety limit to prevent infinite loop or scanning long videos without keyframes
    int frame_count = 0;

    // First attempt: decode starting from seek target
    while (av_read_frame(format_ctx, packet) >= 0 && frame_count < max_frames_to_read) {
        if (packet->stream_index == video_stream_idx) {
            frame_count++;
            int response = avcodec_send_packet(codec_ctx, packet);
            if (response < 0) {
                av_packet_unref(packet);
                break;
            }

            response = avcodec_receive_frame(codec_ctx, frame);
            if (response == 0) {
                LOGD("avcodec_receive_frame success: frame width=%d, height=%d, format=%d", frame->width, frame->height, frame->format);
                jboolean is_black = JNI_TRUE;
                // Got a decoded frame! Let's lock the bitmap pixels and scale/convert it.
                if (AndroidBitmap_lockPixels(env, bitmap, &bmp_pixels) >= 0 && bmp_pixels) {
                    enum AVPixelFormat dst_pix_fmt;
                    if (bmp_info.format == ANDROID_BITMAP_FORMAT_RGBA_8888) {
                        dst_pix_fmt = AV_PIX_FMT_RGBA;
                    } else {
                        dst_pix_fmt = AV_PIX_FMT_RGB565;
                    }

                    struct SwsContext *sws_ctx = sws_getContext(
                            frame->width, frame->height, frame->format,
                            bmp_info.width, bmp_info.height, dst_pix_fmt,
                            SWS_BILINEAR, NULL, NULL, NULL);

                    LOGD("sws_getContext result: %p (dst_pix_fmt=%d)", sws_ctx, dst_pix_fmt);

                    if (sws_ctx) {
                        uint8_t *dst_data[4] = { (uint8_t *)bmp_pixels, NULL, NULL, NULL };
                        int dst_linesize[4] = { bmp_info.stride, 0, 0, 0 };

                        int scale_res = sws_scale(sws_ctx, (const uint8_t *const *)frame->data, frame->linesize,
                                  0, frame->height, dst_data, dst_linesize);
                        LOGD("sws_scale slice height: %d", scale_res);

                        process_bitmap_pixels(&bmp_info, bmp_pixels, &is_black);
                        sws_freeContext(sws_ctx);
                        success = JNI_TRUE;
                    } else {
                        LOGE("sws_getContext failed");
                    }
                    AndroidBitmap_unlockPixels(env, bitmap);
                } else {
                    LOGE("AndroidBitmap_lockPixels failed");
                }
                av_packet_unref(packet);

                if (!is_black) {
                    LOGD("Found non-black frame at frame_count=%d. Exiting loop.", frame_count);
                    break;
                } else {
                    LOGD("Frame %d was black, continuing search...", frame_count);
                }
            } else if (response == AVERROR(EAGAIN)) {
                // Try reading more packets
            } else {
                av_packet_unref(packet);
                break;
            }
        }
        av_packet_unref(packet);
    }

    // Second attempt: if seek target yielded no frames (possibly due to truncated/partial files), retry from the beginning
    if (!success && time_percent > 0) {
        LOGD("Seek target yielded no frames (possibly truncated file), retrying from the beginning");
        av_seek_frame(format_ctx, video_stream_idx, 0, AVSEEK_FLAG_BACKWARD);
        avcodec_flush_buffers(codec_ctx);
        frame_count = 0;

        while (av_read_frame(format_ctx, packet) >= 0 && frame_count < max_frames_to_read) {
            if (packet->stream_index == video_stream_idx) {
                frame_count++;
                int response = avcodec_send_packet(codec_ctx, packet);
                if (response < 0) {
                    av_packet_unref(packet);
                    break;
                }

                response = avcodec_receive_frame(codec_ctx, frame);
                if (response == 0) {
                    LOGD("avcodec_receive_frame fallback success: frame width=%d, height=%d, format=%d", frame->width, frame->height, frame->format);
                    jboolean is_black = JNI_TRUE;
                    if (AndroidBitmap_lockPixels(env, bitmap, &bmp_pixels) >= 0 && bmp_pixels) {
                        enum AVPixelFormat dst_pix_fmt;
                        if (bmp_info.format == ANDROID_BITMAP_FORMAT_RGBA_8888) {
                            dst_pix_fmt = AV_PIX_FMT_RGBA;
                        } else {
                            dst_pix_fmt = AV_PIX_FMT_RGB565;
                        }

                        struct SwsContext *sws_ctx = sws_getContext(
                                frame->width, frame->height, frame->format,
                                bmp_info.width, bmp_info.height, dst_pix_fmt,
                                SWS_BILINEAR, NULL, NULL, NULL);

                        LOGD("sws_getContext fallback result: %p (dst_pix_fmt=%d)", sws_ctx, dst_pix_fmt);

                        if (sws_ctx) {
                            uint8_t *dst_data[4] = { (uint8_t *)bmp_pixels, NULL, NULL, NULL };
                            int dst_linesize[4] = { bmp_info.stride, 0, 0, 0 };

                            int scale_res = sws_scale(sws_ctx, (const uint8_t *const *)frame->data, frame->linesize,
                                      0, frame->height, dst_data, dst_linesize);
                            LOGD("sws_scale fallback slice height: %d", scale_res);

                            process_bitmap_pixels(&bmp_info, bmp_pixels, &is_black);
                            sws_freeContext(sws_ctx);
                            success = JNI_TRUE;
                        } else {
                            LOGE("sws_getContext fallback failed");
                        }
                        AndroidBitmap_unlockPixels(env, bitmap);
                    } else {
                        LOGE("AndroidBitmap_lockPixels fallback failed");
                    }
                    av_packet_unref(packet);

                    if (!is_black) {
                        LOGD("Found fallback non-black frame at frame_count=%d. Exiting loop.", frame_count);
                        break;
                    } else {
                        LOGD("Fallback frame %d was black, continuing search...", frame_count);
                    }
                } else if (response == AVERROR(EAGAIN)) {
                    // Try reading more packets
                } else {
                    av_packet_unref(packet);
                    break;
                }
            }
            av_packet_unref(packet);
        }
    }

    av_frame_free(&frame);
    av_packet_free(&packet);
    avcodec_free_context(&codec_ctx);
    avformat_close_input(&format_ctx);

    return success;
}

JNIEXPORT jstring JNICALL
Java_za_kilowatch_ultimatefilemanager_media_FFmpegMediaHelper_nativeGetMediaInfo(
        JNIEnv *env, jobject thiz, jstring media_path) {
    const char *path = (*env)->GetStringUTFChars(env, media_path, NULL);
    if (!path) return NULL;

    AVFormatContext *format_ctx = NULL;
    if (avformat_open_input(&format_ctx, path, NULL, NULL) != 0) {
        (*env)->ReleaseStringUTFChars(env, media_path, path);
        return NULL;
    }
    (*env)->ReleaseStringUTFChars(env, media_path, path);

    if (avformat_find_stream_info(format_ctx, NULL) < 0) {
        avformat_close_input(&format_ctx);
        return NULL;
    }

    char info[4096];
    int offset = 0;
    offset += snprintf(info + offset, sizeof(info) - offset,
        "{\"format\":\"%s\",\"duration_sec\":%lld,\"bitrate\":%lld,\"streams\":[",
        format_ctx->iformat ? format_ctx->iformat->name : "unknown",
        (long long)(format_ctx->duration / AV_TIME_BASE),
        (long long)format_ctx->bit_rate);

    for (unsigned int i = 0; i < format_ctx->nb_streams; i++) {
        AVStream *st = format_ctx->streams[i];
        AVCodecParameters *codecpar = st->codecpar;
        const char *type_str = "other";
        if (codecpar->codec_type == AVMEDIA_TYPE_VIDEO) type_str = "video";
        else if (codecpar->codec_type == AVMEDIA_TYPE_AUDIO) type_str = "audio";
        else if (codecpar->codec_type == AVMEDIA_TYPE_SUBTITLE) type_str = "subtitle";

        AVDictionaryEntry *lang_entry = av_dict_get(st->metadata, "language", NULL, 0);
        const char *lang = lang_entry ? lang_entry->value : "";
        AVDictionaryEntry *title_entry = av_dict_get(st->metadata, "title", NULL, 0);
        const char *title = title_entry ? title_entry->value : "";

        const char *codec_name = avcodec_get_name(codecpar->codec_id);

        if (i > 0 && offset < (int)sizeof(info) - 1) {
            offset += snprintf(info + offset, sizeof(info) - offset, ",");
        }

        if (codecpar->codec_type == AVMEDIA_TYPE_VIDEO) {
            double fps = 0.0;
            if (st->r_frame_rate.den > 0) {
                fps = av_q2d(st->r_frame_rate);
            }
            offset += snprintf(info + offset, sizeof(info) - offset,
                "{\"index\":%u,\"type\":\"%s\",\"codec\":\"%s\",\"width\":%d,\"height\":%d,\"fps\":%.2f,\"bitrate\":%lld,\"lang\":\"%s\",\"title\":\"%s\"}",
                i, type_str, codec_name, codecpar->width, codecpar->height, fps, (long long)codecpar->bit_rate, lang, title);
        } else if (codecpar->codec_type == AVMEDIA_TYPE_AUDIO) {
            offset += snprintf(info + offset, sizeof(info) - offset,
                "{\"index\":%u,\"type\":\"%s\",\"codec\":\"%s\",\"channels\":%d,\"sample_rate\":%d,\"bitrate\":%lld,\"lang\":\"%s\",\"title\":\"%s\"}",
                i, type_str, codec_name, codecpar->ch_layout.nb_channels, codecpar->sample_rate, (long long)codecpar->bit_rate, lang, title);
        } else {
            offset += snprintf(info + offset, sizeof(info) - offset,
                "{\"index\":%u,\"type\":\"%s\",\"codec\":\"%s\",\"lang\":\"%s\",\"title\":\"%s\"}",
                i, type_str, codec_name, lang, title);
        }
    }

    if (offset < (int)sizeof(info) - 3) {
        offset += snprintf(info + offset, sizeof(info) - offset, "]}");
    }

    avformat_close_input(&format_ctx);
    return (*env)->NewStringUTF(env, info);
}

JNIEXPORT jboolean JNICALL
Java_za_kilowatch_ultimatefilemanager_media_FFmpegMediaHelper_nativeExtractSubtitle(
        JNIEnv *env, jobject thiz, jstring media_path, jint target_stream_idx, jstring output_path) {
    const char *in_path = (*env)->GetStringUTFChars(env, media_path, NULL);
    const char *out_path = (*env)->GetStringUTFChars(env, output_path, NULL);
    if (!in_path || !out_path) {
        if (in_path) (*env)->ReleaseStringUTFChars(env, media_path, in_path);
        if (out_path) (*env)->ReleaseStringUTFChars(env, output_path, out_path);
        return JNI_FALSE;
    }

    AVFormatContext *in_ctx = NULL;
    if (avformat_open_input(&in_ctx, in_path, NULL, NULL) != 0) {
        (*env)->ReleaseStringUTFChars(env, media_path, in_path);
        (*env)->ReleaseStringUTFChars(env, output_path, out_path);
        return JNI_FALSE;
    }

    if (avformat_find_stream_info(in_ctx, NULL) < 0) {
        avformat_close_input(&in_ctx);
        (*env)->ReleaseStringUTFChars(env, media_path, in_path);
        (*env)->ReleaseStringUTFChars(env, output_path, out_path);
        return JNI_FALSE;
    }

    int sub_stream_idx = target_stream_idx;
    if (sub_stream_idx < 0) {
        for (unsigned int i = 0; i < in_ctx->nb_streams; i++) {
            if (in_ctx->streams[i]->codecpar->codec_type == AVMEDIA_TYPE_SUBTITLE) {
                sub_stream_idx = i;
                break;
            }
        }
    }

    if (sub_stream_idx < 0 || sub_stream_idx >= (int)in_ctx->nb_streams) {
        avformat_close_input(&in_ctx);
        (*env)->ReleaseStringUTFChars(env, media_path, in_path);
        (*env)->ReleaseStringUTFChars(env, output_path, out_path);
        return JNI_FALSE;
    }

    AVFormatContext *out_ctx = NULL;
    if (avformat_alloc_output_context2(&out_ctx, NULL, "srt", out_path) < 0 || !out_ctx) {
        if (avformat_alloc_output_context2(&out_ctx, NULL, NULL, out_path) < 0 || !out_ctx) {
            avformat_close_input(&in_ctx);
            (*env)->ReleaseStringUTFChars(env, media_path, in_path);
            (*env)->ReleaseStringUTFChars(env, output_path, out_path);
            return JNI_FALSE;
        }
    }

    AVStream *in_stream = in_ctx->streams[sub_stream_idx];
    AVStream *out_stream = avformat_new_stream(out_ctx, NULL);
    if (!out_stream) {
        avformat_free_context(out_ctx);
        avformat_close_input(&in_ctx);
        (*env)->ReleaseStringUTFChars(env, media_path, in_path);
        (*env)->ReleaseStringUTFChars(env, output_path, out_path);
        return JNI_FALSE;
    }

    if (avcodec_parameters_copy(out_stream->codecpar, in_stream->codecpar) < 0) {
        avformat_free_context(out_ctx);
        avformat_close_input(&in_ctx);
        (*env)->ReleaseStringUTFChars(env, media_path, in_path);
        (*env)->ReleaseStringUTFChars(env, output_path, out_path);
        return JNI_FALSE;
    }
    out_stream->codecpar->codec_tag = 0;

    if (!(out_ctx->oformat->flags & AVFMT_NOFILE)) {
        if (avio_open(&out_ctx->pb, out_path, AVIO_FLAG_WRITE) < 0) {
            avformat_free_context(out_ctx);
            avformat_close_input(&in_ctx);
            (*env)->ReleaseStringUTFChars(env, media_path, in_path);
            (*env)->ReleaseStringUTFChars(env, output_path, out_path);
            return JNI_FALSE;
        }
    }

    if (avformat_write_header(out_ctx, NULL) < 0) {
        if (out_ctx->pb) avio_closep(&out_ctx->pb);
        avformat_free_context(out_ctx);
        avformat_close_input(&in_ctx);
        (*env)->ReleaseStringUTFChars(env, media_path, in_path);
        (*env)->ReleaseStringUTFChars(env, output_path, out_path);
        return JNI_FALSE;
    }

    AVPacket *pkt = av_packet_alloc();
    while (av_read_frame(in_ctx, pkt) >= 0) {
        if (pkt->stream_index == sub_stream_idx) {
            pkt->stream_index = out_stream->index;
            av_packet_rescale_ts(pkt, in_stream->time_base, out_stream->time_base);
            av_interleaved_write_frame(out_ctx, pkt);
        }
        av_packet_unref(pkt);
    }
    av_packet_free(&pkt);

    av_write_trailer(out_ctx);

    if (out_ctx->pb) avio_closep(&out_ctx->pb);
    avformat_free_context(out_ctx);
    avformat_close_input(&in_ctx);

    (*env)->ReleaseStringUTFChars(env, media_path, in_path);
    (*env)->ReleaseStringUTFChars(env, output_path, out_path);
    return JNI_TRUE;
}

JNIEXPORT jboolean JNICALL
Java_za_kilowatch_ultimatefilemanager_media_FFmpegMediaHelper_nativeExtractAudio(
        JNIEnv *env, jobject thiz, jstring media_path, jint target_stream_idx, jstring output_path) {
    const char *in_path = (*env)->GetStringUTFChars(env, media_path, NULL);
    const char *out_path = (*env)->GetStringUTFChars(env, output_path, NULL);
    if (!in_path || !out_path) {
        if (in_path) (*env)->ReleaseStringUTFChars(env, media_path, in_path);
        if (out_path) (*env)->ReleaseStringUTFChars(env, output_path, out_path);
        return JNI_FALSE;
    }

    AVFormatContext *in_ctx = NULL;
    if (avformat_open_input(&in_ctx, in_path, NULL, NULL) != 0) {
        LOGE("nativeExtractAudio: avformat_open_input failed for %s", in_path);
        (*env)->ReleaseStringUTFChars(env, media_path, in_path);
        (*env)->ReleaseStringUTFChars(env, output_path, out_path);
        return JNI_FALSE;
    }

    if (avformat_find_stream_info(in_ctx, NULL) < 0) {
        LOGE("nativeExtractAudio: avformat_find_stream_info failed for %s", in_path);
        avformat_close_input(&in_ctx);
        (*env)->ReleaseStringUTFChars(env, media_path, in_path);
        (*env)->ReleaseStringUTFChars(env, output_path, out_path);
        return JNI_FALSE;
    }

    int audio_stream_idx = target_stream_idx;
    if (audio_stream_idx < 0 || audio_stream_idx >= (int)in_ctx->nb_streams ||
        in_ctx->streams[audio_stream_idx]->codecpar->codec_type != AVMEDIA_TYPE_AUDIO) {
        audio_stream_idx = av_find_best_stream(in_ctx, AVMEDIA_TYPE_AUDIO, -1, -1, NULL, 0);
    }

    if (audio_stream_idx < 0) {
        LOGE("nativeExtractAudio: no audio stream found in %s", in_path);
        avformat_close_input(&in_ctx);
        (*env)->ReleaseStringUTFChars(env, media_path, in_path);
        (*env)->ReleaseStringUTFChars(env, output_path, out_path);
        return JNI_FALSE;
    }

    AVStream *in_stream = in_ctx->streams[audio_stream_idx];

    AVFormatContext *out_ctx = NULL;
    if (avformat_alloc_output_context2(&out_ctx, NULL, NULL, out_path) < 0 || !out_ctx) {
        // Fallback: try deducing format name from extension
        const char *fmt_name = NULL;
        if (strstr(out_path, ".ac3")) fmt_name = "ac3";
        else if (strstr(out_path, ".eac3")) fmt_name = "eac3";
        else if (strstr(out_path, ".dts")) fmt_name = "dts";
        else if (strstr(out_path, ".thd") || strstr(out_path, ".truehd")) fmt_name = "truehd";
        else if (strstr(out_path, ".wav")) fmt_name = "wav";
        else if (strstr(out_path, ".flac")) fmt_name = "flac";
        else if (strstr(out_path, ".opus")) fmt_name = "opus";
        else if (strstr(out_path, ".ogg")) fmt_name = "ogg";
        else if (strstr(out_path, ".mp3")) fmt_name = "mp3";
        else if (strstr(out_path, ".m4a")) fmt_name = "ipod";
        else if (strstr(out_path, ".mka")) fmt_name = "matroska";

        if (fmt_name) {
            avformat_alloc_output_context2(&out_ctx, NULL, fmt_name, out_path);
        }
    }

    if (!out_ctx) {
        LOGE("nativeExtractAudio: avformat_alloc_output_context2 failed for %s", out_path);
        avformat_close_input(&in_ctx);
        (*env)->ReleaseStringUTFChars(env, media_path, in_path);
        (*env)->ReleaseStringUTFChars(env, output_path, out_path);
        return JNI_FALSE;
    }

    AVStream *out_stream = avformat_new_stream(out_ctx, NULL);
    if (!out_stream) {
        LOGE("nativeExtractAudio: avformat_new_stream failed");
        avformat_free_context(out_ctx);
        avformat_close_input(&in_ctx);
        (*env)->ReleaseStringUTFChars(env, media_path, in_path);
        (*env)->ReleaseStringUTFChars(env, output_path, out_path);
        return JNI_FALSE;
    }

    if (avcodec_parameters_copy(out_stream->codecpar, in_stream->codecpar) < 0) {
        LOGE("nativeExtractAudio: avcodec_parameters_copy failed");
        avformat_free_context(out_ctx);
        avformat_close_input(&in_ctx);
        (*env)->ReleaseStringUTFChars(env, media_path, in_path);
        (*env)->ReleaseStringUTFChars(env, output_path, out_path);
        return JNI_FALSE;
    }
    out_stream->codecpar->codec_tag = 0;

    if (out_ctx->oformat->name &&
        (strcmp(out_ctx->oformat->name, "mp4") == 0 || strcmp(out_ctx->oformat->name, "ipod") == 0)) {
        av_dict_set(&out_ctx->metadata, "movflags", "faststart", 0);
    }

    if (!(out_ctx->oformat->flags & AVFMT_NOFILE)) {
        if (avio_open(&out_ctx->pb, out_path, AVIO_FLAG_WRITE) < 0) {
            LOGE("nativeExtractAudio: avio_open failed for %s", out_path);
            avformat_free_context(out_ctx);
            avformat_close_input(&in_ctx);
            (*env)->ReleaseStringUTFChars(env, media_path, in_path);
            (*env)->ReleaseStringUTFChars(env, output_path, out_path);
            return JNI_FALSE;
        }
    }

    int header_err = avformat_write_header(out_ctx, NULL);
    if (header_err < 0) {
        char errbuf[256];
        av_strerror(header_err, errbuf, sizeof(errbuf));
        LOGE("nativeExtractAudio: avformat_write_header failed for %s: %d (%s), codec: %s",
             out_path, header_err, errbuf, avcodec_get_name(in_stream->codecpar->codec_id));
        if (out_ctx->pb) avio_closep(&out_ctx->pb);
        avformat_free_context(out_ctx);
        avformat_close_input(&in_ctx);
        (*env)->ReleaseStringUTFChars(env, media_path, in_path);
        (*env)->ReleaseStringUTFChars(env, output_path, out_path);
        return JNI_FALSE;
    }

    int64_t cur_pts = 0;
    int packets_written = 0;
    AVPacket *pkt = av_packet_alloc();
    while (av_read_frame(in_ctx, pkt) >= 0) {
        if (pkt->stream_index == audio_stream_idx) {
            pkt->stream_index = out_stream->index;
            pkt->pos = -1;

            // Rescale timestamps to output time base
            av_packet_rescale_ts(pkt, in_stream->time_base, out_stream->time_base);

            // Audio packets have no B-frames; enforce non-negative, monotonically non-decreasing DTS
            if (pkt->pts == AV_NOPTS_VALUE || pkt->pts < cur_pts) {
                pkt->pts = cur_pts;
            }
            pkt->dts = pkt->pts;

            int64_t duration = pkt->duration;
            if (duration <= 0) {
                if (out_stream->codecpar->frame_size > 0) {
                    duration = out_stream->codecpar->frame_size;
                } else if (out_stream->codecpar->sample_rate > 0) {
                    duration = av_rescale_q(1024, (AVRational){1, out_stream->codecpar->sample_rate}, out_stream->time_base);
                } else {
                    duration = 1;
                }
            }
            if (duration <= 0) duration = 1;
            pkt->duration = duration;
            cur_pts = pkt->pts + duration;

            if (av_interleaved_write_frame(out_ctx, pkt) >= 0) {
                packets_written++;
            }
        }
        av_packet_unref(pkt);
    }
    av_packet_free(&pkt);

    // Flush any buffered frames in the interleaver
    av_interleaved_write_frame(out_ctx, NULL);

    av_write_trailer(out_ctx);

    if (out_ctx->pb) avio_closep(&out_ctx->pb);
    avformat_free_context(out_ctx);
    avformat_close_input(&in_ctx);

    (*env)->ReleaseStringUTFChars(env, media_path, in_path);
    (*env)->ReleaseStringUTFChars(env, output_path, out_path);

    if (packets_written == 0) {
        LOGE("nativeExtractAudio: zero audio packets written to %s", out_path);
        return JNI_FALSE;
    }

    return JNI_TRUE;
}

JNIEXPORT jboolean JNICALL
Java_za_kilowatch_ultimatefilemanager_media_FFmpegMediaHelper_nativeTranscodeAudio(
        JNIEnv *env, jobject thiz, jstring media_path, jint target_stream_idx, jstring output_path) {
    const char *in_path = (*env)->GetStringUTFChars(env, media_path, NULL);
    const char *out_path = (*env)->GetStringUTFChars(env, output_path, NULL);
    if (!in_path || !out_path) {
        if (in_path) (*env)->ReleaseStringUTFChars(env, media_path, in_path);
        if (out_path) (*env)->ReleaseStringUTFChars(env, output_path, out_path);
        return JNI_FALSE;
    }

    AVFormatContext *in_ctx = NULL;
    if (avformat_open_input(&in_ctx, in_path, NULL, NULL) != 0) {
        LOGE("nativeTranscodeAudio: avformat_open_input failed for %s", in_path);
        (*env)->ReleaseStringUTFChars(env, media_path, in_path);
        (*env)->ReleaseStringUTFChars(env, output_path, out_path);
        return JNI_FALSE;
    }

    if (avformat_find_stream_info(in_ctx, NULL) < 0) {
        LOGE("nativeTranscodeAudio: avformat_find_stream_info failed for %s", in_path);
        avformat_close_input(&in_ctx);
        (*env)->ReleaseStringUTFChars(env, media_path, in_path);
        (*env)->ReleaseStringUTFChars(env, output_path, out_path);
        return JNI_FALSE;
    }

    int audio_stream_idx = target_stream_idx;
    if (audio_stream_idx < 0 || audio_stream_idx >= (int)in_ctx->nb_streams ||
        in_ctx->streams[audio_stream_idx]->codecpar->codec_type != AVMEDIA_TYPE_AUDIO) {
        audio_stream_idx = av_find_best_stream(in_ctx, AVMEDIA_TYPE_AUDIO, -1, -1, NULL, 0);
    }

    if (audio_stream_idx < 0) {
        LOGE("nativeTranscodeAudio: no audio stream found in %s", in_path);
        avformat_close_input(&in_ctx);
        (*env)->ReleaseStringUTFChars(env, media_path, in_path);
        (*env)->ReleaseStringUTFChars(env, output_path, out_path);
        return JNI_FALSE;
    }

    AVStream *in_stream = in_ctx->streams[audio_stream_idx];

    // Find and open decoder
    const AVCodec *dec = avcodec_find_decoder(in_stream->codecpar->codec_id);
    if (!dec) {
        LOGE("nativeTranscodeAudio: decoder not found for %s", avcodec_get_name(in_stream->codecpar->codec_id));
        avformat_close_input(&in_ctx);
        (*env)->ReleaseStringUTFChars(env, media_path, in_path);
        (*env)->ReleaseStringUTFChars(env, output_path, out_path);
        return JNI_FALSE;
    }

    AVCodecContext *dec_ctx = avcodec_alloc_context3(dec);
    if (!dec_ctx || avcodec_parameters_to_context(dec_ctx, in_stream->codecpar) < 0 || avcodec_open2(dec_ctx, dec, NULL) < 0) {
        LOGE("nativeTranscodeAudio: failed to open decoder");
        if (dec_ctx) avcodec_free_context(&dec_ctx);
        avformat_close_input(&in_ctx);
        (*env)->ReleaseStringUTFChars(env, media_path, in_path);
        (*env)->ReleaseStringUTFChars(env, output_path, out_path);
        return JNI_FALSE;
    }

    // Allocate output context for .m4a (ipod format)
    AVFormatContext *out_ctx = NULL;
    if (avformat_alloc_output_context2(&out_ctx, NULL, "ipod", out_path) < 0 || !out_ctx) {
        LOGE("nativeTranscodeAudio: avformat_alloc_output_context2 failed for %s", out_path);
        avcodec_free_context(&dec_ctx);
        avformat_close_input(&in_ctx);
        (*env)->ReleaseStringUTFChars(env, media_path, in_path);
        (*env)->ReleaseStringUTFChars(env, output_path, out_path);
        return JNI_FALSE;
    }

    // Find and open AAC encoder
    const AVCodec *enc = avcodec_find_encoder(AV_CODEC_ID_AAC);
    if (!enc) {
        LOGE("nativeTranscodeAudio: AAC encoder not found");
        avformat_free_context(out_ctx);
        avcodec_free_context(&dec_ctx);
        avformat_close_input(&in_ctx);
        (*env)->ReleaseStringUTFChars(env, media_path, in_path);
        (*env)->ReleaseStringUTFChars(env, output_path, out_path);
        return JNI_FALSE;
    }

    AVCodecContext *enc_ctx = avcodec_alloc_context3(enc);
    if (!enc_ctx) {
        avformat_free_context(out_ctx);
        avcodec_free_context(&dec_ctx);
        avformat_close_input(&in_ctx);
        (*env)->ReleaseStringUTFChars(env, media_path, in_path);
        (*env)->ReleaseStringUTFChars(env, output_path, out_path);
        return JNI_FALSE;
    }

    enc_ctx->sample_rate = dec_ctx->sample_rate > 0 ? dec_ctx->sample_rate : 48000;
    enc_ctx->sample_fmt = AV_SAMPLE_FMT_FLTP;
    enc_ctx->bit_rate = 192000;
    enc_ctx->ch_layout = (AVChannelLayout)AV_CHANNEL_LAYOUT_STEREO;

    if (out_ctx->oformat->flags & AVFMT_GLOBALHEADER) {
        enc_ctx->flags |= AV_CODEC_FLAG_GLOBAL_HEADER;
    }

    if (avcodec_open2(enc_ctx, enc, NULL) < 0) {
        LOGE("nativeTranscodeAudio: failed to open AAC encoder");
        avcodec_free_context(&enc_ctx);
        avformat_free_context(out_ctx);
        avcodec_free_context(&dec_ctx);
        avformat_close_input(&in_ctx);
        (*env)->ReleaseStringUTFChars(env, media_path, in_path);
        (*env)->ReleaseStringUTFChars(env, output_path, out_path);
        return JNI_FALSE;
    }

    AVStream *out_stream = avformat_new_stream(out_ctx, NULL);
    if (!out_stream || avcodec_parameters_from_context(out_stream->codecpar, enc_ctx) < 0) {
        LOGE("nativeTranscodeAudio: avformat_new_stream failed");
        avcodec_free_context(&enc_ctx);
        avformat_free_context(out_ctx);
        avcodec_free_context(&dec_ctx);
        avformat_close_input(&in_ctx);
        (*env)->ReleaseStringUTFChars(env, media_path, in_path);
        (*env)->ReleaseStringUTFChars(env, output_path, out_path);
        return JNI_FALSE;
    }
    out_stream->time_base = (AVRational){1, enc_ctx->sample_rate};

    // Open output IO
    if (!(out_ctx->oformat->flags & AVFMT_NOFILE)) {
        if (avio_open(&out_ctx->pb, out_path, AVIO_FLAG_WRITE) < 0) {
            LOGE("nativeTranscodeAudio: avio_open failed for %s", out_path);
            avcodec_free_context(&enc_ctx);
            avformat_free_context(out_ctx);
            avcodec_free_context(&dec_ctx);
            avformat_close_input(&in_ctx);
            (*env)->ReleaseStringUTFChars(env, media_path, in_path);
            (*env)->ReleaseStringUTFChars(env, output_path, out_path);
            return JNI_FALSE;
        }
    }

    av_dict_set(&out_ctx->metadata, "movflags", "faststart", 0);

    if (avformat_write_header(out_ctx, NULL) < 0) {
        LOGE("nativeTranscodeAudio: avformat_write_header failed");
        if (out_ctx->pb) avio_closep(&out_ctx->pb);
        avcodec_free_context(&enc_ctx);
        avformat_free_context(out_ctx);
        avcodec_free_context(&dec_ctx);
        avformat_close_input(&in_ctx);
        (*env)->ReleaseStringUTFChars(env, media_path, in_path);
        (*env)->ReleaseStringUTFChars(env, output_path, out_path);
        return JNI_FALSE;
    }

    // Initialize resampler
    SwrContext *swr_ctx = NULL;
    int swr_err = swr_alloc_set_opts2(
        &swr_ctx,
        &enc_ctx->ch_layout, enc_ctx->sample_fmt, enc_ctx->sample_rate,
        &dec_ctx->ch_layout, dec_ctx->sample_fmt, dec_ctx->sample_rate,
        0, NULL);
    if (swr_err < 0 || !swr_ctx || swr_init(swr_ctx) < 0) {
        LOGE("nativeTranscodeAudio: swr_init failed");
        if (swr_ctx) swr_free(&swr_ctx);
        if (out_ctx->pb) avio_closep(&out_ctx->pb);
        avcodec_free_context(&enc_ctx);
        avformat_free_context(out_ctx);
        avcodec_free_context(&dec_ctx);
        avformat_close_input(&in_ctx);
        (*env)->ReleaseStringUTFChars(env, media_path, in_path);
        (*env)->ReleaseStringUTFChars(env, output_path, out_path);
        return JNI_FALSE;
    }

    // Audio FIFO buffer for 1024-sample AAC frames
    AVAudioFifo *fifo = av_audio_fifo_alloc(enc_ctx->sample_fmt, enc_ctx->ch_layout.nb_channels, 1024 * 4);
    if (!fifo) {
        LOGE("nativeTranscodeAudio: av_audio_fifo_alloc failed");
        swr_free(&swr_ctx);
        if (out_ctx->pb) avio_closep(&out_ctx->pb);
        avcodec_free_context(&enc_ctx);
        avformat_free_context(out_ctx);
        avcodec_free_context(&dec_ctx);
        avformat_close_input(&in_ctx);
        (*env)->ReleaseStringUTFChars(env, media_path, in_path);
        (*env)->ReleaseStringUTFChars(env, output_path, out_path);
        return JNI_FALSE;
    }

    AVFrame *in_frame = av_frame_alloc();
    AVFrame *enc_frame = av_frame_alloc();
    enc_frame->nb_samples = enc_ctx->frame_size > 0 ? enc_ctx->frame_size : 1024;
    enc_frame->format = enc_ctx->sample_fmt;
    av_channel_layout_copy(&enc_frame->ch_layout, &enc_ctx->ch_layout);
    enc_frame->sample_rate = enc_ctx->sample_rate;
    av_frame_get_buffer(enc_frame, 0);

    AVPacket *in_pkt = av_packet_alloc();
    AVPacket *out_pkt = av_packet_alloc();
    int64_t pts = 0;
    int frames_encoded = 0;

    while (av_read_frame(in_ctx, in_pkt) >= 0) {
        if (in_pkt->stream_index == audio_stream_idx) {
            if (avcodec_send_packet(dec_ctx, in_pkt) >= 0) {
                while (avcodec_receive_frame(dec_ctx, in_frame) == 0) {
                    // Resample to encoder format
                    int max_dst_nb_samples = av_rescale_rnd(
                        swr_get_delay(swr_ctx, dec_ctx->sample_rate) + in_frame->nb_samples,
                        enc_ctx->sample_rate, dec_ctx->sample_rate, AV_ROUND_UP);

                    uint8_t **resampled_data = NULL;
                    int resampled_linesize = 0;
                    av_samples_alloc_array_and_samples(&resampled_data, &resampled_linesize,
                                                       enc_ctx->ch_layout.nb_channels, max_dst_nb_samples,
                                                       enc_ctx->sample_fmt, 0);

                    int nb_samples_out = swr_convert(swr_ctx, resampled_data, max_dst_nb_samples,
                                                     (const uint8_t **)in_frame->data, in_frame->nb_samples);
                    if (nb_samples_out > 0) {
                        if (av_audio_fifo_realloc(fifo, av_audio_fifo_size(fifo) + nb_samples_out) >= 0) {
                            av_audio_fifo_write(fifo, (void **)resampled_data, nb_samples_out);
                        }
                    }
                    if (resampled_data) {
                        av_freep(&resampled_data[0]);
                        av_freep(&resampled_data);
                    }

                    // Encode full 1024-sample frames from FIFO
                    while (av_audio_fifo_size(fifo) >= enc_frame->nb_samples) {
                        av_frame_make_writable(enc_frame);
                        av_audio_fifo_read(fifo, (void **)enc_frame->data, enc_frame->nb_samples);
                        enc_frame->pts = pts;
                        pts += enc_frame->nb_samples;

                        if (avcodec_send_frame(enc_ctx, enc_frame) >= 0) {
                            while (avcodec_receive_packet(enc_ctx, out_pkt) == 0) {
                                av_packet_rescale_ts(out_pkt, enc_ctx->time_base, out_stream->time_base);
                                out_pkt->stream_index = out_stream->index;
                                av_interleaved_write_frame(out_ctx, out_pkt);
                                av_packet_unref(out_pkt);
                                frames_encoded++;
                            }
                        }
                    }
                }
            }
        }
        av_packet_unref(in_pkt);
    }

    // Flush decoder
    avcodec_send_packet(dec_ctx, NULL);
    while (avcodec_receive_frame(dec_ctx, in_frame) == 0) {
        int max_dst_nb_samples = av_rescale_rnd(
            swr_get_delay(swr_ctx, dec_ctx->sample_rate) + in_frame->nb_samples,
            enc_ctx->sample_rate, dec_ctx->sample_rate, AV_ROUND_UP);
        uint8_t **resampled_data = NULL;
        int resampled_linesize = 0;
        av_samples_alloc_array_and_samples(&resampled_data, &resampled_linesize,
                                           enc_ctx->ch_layout.nb_channels, max_dst_nb_samples,
                                           enc_ctx->sample_fmt, 0);
        int nb_samples_out = swr_convert(swr_ctx, resampled_data, max_dst_nb_samples,
                                         (const uint8_t **)in_frame->data, in_frame->nb_samples);
        if (nb_samples_out > 0) {
            if (av_audio_fifo_realloc(fifo, av_audio_fifo_size(fifo) + nb_samples_out) >= 0) {
                av_audio_fifo_write(fifo, (void **)resampled_data, nb_samples_out);
            }
        }
        if (resampled_data) {
            av_freep(&resampled_data[0]);
            av_freep(&resampled_data);
        }
    }

    // Flush any remaining samples in FIFO (pad with silence if needed for last frame)
    int remaining = av_audio_fifo_size(fifo);
    if (remaining > 0) {
        av_frame_make_writable(enc_frame);
        // Zero all samples first
        for (int ch = 0; ch < enc_ctx->ch_layout.nb_channels; ch++) {
            memset(enc_frame->data[ch], 0, enc_frame->nb_samples * sizeof(float));
        }
        av_audio_fifo_read(fifo, (void **)enc_frame->data, remaining);
        enc_frame->pts = pts;
        pts += enc_frame->nb_samples;
        if (avcodec_send_frame(enc_ctx, enc_frame) >= 0) {
            while (avcodec_receive_packet(enc_ctx, out_pkt) == 0) {
                av_packet_rescale_ts(out_pkt, enc_ctx->time_base, out_stream->time_base);
                out_pkt->stream_index = out_stream->index;
                av_interleaved_write_frame(out_ctx, out_pkt);
                av_packet_unref(out_pkt);
                frames_encoded++;
            }
        }
    }

    // Flush encoder
    avcodec_send_frame(enc_ctx, NULL);
    while (avcodec_receive_packet(enc_ctx, out_pkt) == 0) {
        av_packet_rescale_ts(out_pkt, enc_ctx->time_base, out_stream->time_base);
        out_pkt->stream_index = out_stream->index;
        av_interleaved_write_frame(out_ctx, out_pkt);
        av_packet_unref(out_pkt);
        frames_encoded++;
    }

    av_interleaved_write_frame(out_ctx, NULL);
    av_write_trailer(out_ctx);

    // Cleanup
    av_packet_free(&in_pkt);
    av_packet_free(&out_pkt);
    av_frame_free(&in_frame);
    av_frame_free(&enc_frame);
    av_audio_fifo_free(fifo);
    swr_free(&swr_ctx);
    if (out_ctx->pb) avio_closep(&out_ctx->pb);
    avcodec_free_context(&enc_ctx);
    avformat_free_context(out_ctx);
    avcodec_free_context(&dec_ctx);
    avformat_close_input(&in_ctx);

    (*env)->ReleaseStringUTFChars(env, media_path, in_path);
    (*env)->ReleaseStringUTFChars(env, output_path, out_path);

    if (frames_encoded == 0) {
        LOGE("nativeTranscodeAudio: zero frames encoded for %s", out_path);
        return JNI_FALSE;
    }
    return JNI_TRUE;
}

JNIEXPORT jboolean JNICALL
Java_za_kilowatch_ultimatefilemanager_media_FFmpegMediaHelper_nativeConvertToMp4(
        JNIEnv *env, jobject thiz, jstring media_path, jstring output_path) {
    const char *in_path = (*env)->GetStringUTFChars(env, media_path, NULL);
    const char *out_path = (*env)->GetStringUTFChars(env, output_path, NULL);
    if (!in_path || !out_path) {
        if (in_path) (*env)->ReleaseStringUTFChars(env, media_path, in_path);
        if (out_path) (*env)->ReleaseStringUTFChars(env, output_path, out_path);
        return JNI_FALSE;
    }

    AVFormatContext *in_ctx = NULL;
    if (avformat_open_input(&in_ctx, in_path, NULL, NULL) != 0) {
        (*env)->ReleaseStringUTFChars(env, media_path, in_path);
        (*env)->ReleaseStringUTFChars(env, output_path, out_path);
        return JNI_FALSE;
    }

    if (avformat_find_stream_info(in_ctx, NULL) < 0) {
        avformat_close_input(&in_ctx);
        (*env)->ReleaseStringUTFChars(env, media_path, in_path);
        (*env)->ReleaseStringUTFChars(env, output_path, out_path);
        return JNI_FALSE;
    }

    AVFormatContext *out_ctx = NULL;
    if (avformat_alloc_output_context2(&out_ctx, NULL, "mp4", out_path) < 0 || !out_ctx) {
        avformat_close_input(&in_ctx);
        (*env)->ReleaseStringUTFChars(env, media_path, in_path);
        (*env)->ReleaseStringUTFChars(env, output_path, out_path);
        return JNI_FALSE;
    }

    int *stream_mapping = (int *)calloc(in_ctx->nb_streams, sizeof(int));
    if (!stream_mapping) {
        avformat_free_context(out_ctx);
        avformat_close_input(&in_ctx);
        (*env)->ReleaseStringUTFChars(env, media_path, in_path);
        (*env)->ReleaseStringUTFChars(env, output_path, out_path);
        return JNI_FALSE;
    }

    int stream_idx = 0;
    for (unsigned int i = 0; i < in_ctx->nb_streams; i++) {
        AVStream *in_stream = in_ctx->streams[i];
        AVCodecParameters *in_codecpar = in_stream->codecpar;

        // Map video and audio streams to output
        if (in_codecpar->codec_type != AVMEDIA_TYPE_VIDEO &&
            in_codecpar->codec_type != AVMEDIA_TYPE_AUDIO) {
            stream_mapping[i] = -1;
            continue;
        }

        stream_mapping[i] = stream_idx++;
        AVStream *out_stream = avformat_new_stream(out_ctx, NULL);
        if (!out_stream) {
            free(stream_mapping);
            avformat_free_context(out_ctx);
            avformat_close_input(&in_ctx);
            (*env)->ReleaseStringUTFChars(env, media_path, in_path);
            (*env)->ReleaseStringUTFChars(env, output_path, out_path);
            return JNI_FALSE;
        }

        if (avcodec_parameters_copy(out_stream->codecpar, in_codecpar) < 0) {
            free(stream_mapping);
            avformat_free_context(out_ctx);
            avformat_close_input(&in_ctx);
            (*env)->ReleaseStringUTFChars(env, media_path, in_path);
            (*env)->ReleaseStringUTFChars(env, output_path, out_path);
            return JNI_FALSE;
        }
        out_stream->codecpar->codec_tag = 0;
    }

    if (!(out_ctx->oformat->flags & AVFMT_NOFILE)) {
        if (avio_open(&out_ctx->pb, out_path, AVIO_FLAG_WRITE) < 0) {
            free(stream_mapping);
            avformat_free_context(out_ctx);
            avformat_close_input(&in_ctx);
            (*env)->ReleaseStringUTFChars(env, media_path, in_path);
            (*env)->ReleaseStringUTFChars(env, output_path, out_path);
            return JNI_FALSE;
        }
    }

    // Faststart flag for modern MP4 web/streaming playback
    av_dict_set(&out_ctx->metadata, "movflags", "faststart", 0);

    if (avformat_write_header(out_ctx, NULL) < 0) {
        if (out_ctx->pb) avio_closep(&out_ctx->pb);
        free(stream_mapping);
        avformat_free_context(out_ctx);
        avformat_close_input(&in_ctx);
        (*env)->ReleaseStringUTFChars(env, media_path, in_path);
        (*env)->ReleaseStringUTFChars(env, output_path, out_path);
        return JNI_FALSE;
    }

    AVPacket *pkt = av_packet_alloc();
    while (av_read_frame(in_ctx, pkt) >= 0) {
        int out_idx = stream_mapping[pkt->stream_index];
        if (out_idx >= 0 && out_idx < (int)out_ctx->nb_streams) {
            AVStream *in_stream = in_ctx->streams[pkt->stream_index];
            AVStream *out_stream = out_ctx->streams[out_idx];

            pkt->stream_index = out_idx;
            av_packet_rescale_ts(pkt, in_stream->time_base, out_stream->time_base);
            av_interleaved_write_frame(out_ctx, pkt);
        }
        av_packet_unref(pkt);
    }
    av_packet_free(&pkt);

    av_write_trailer(out_ctx);

    if (out_ctx->pb) avio_closep(&out_ctx->pb);
    free(stream_mapping);
    avformat_free_context(out_ctx);
    avformat_close_input(&in_ctx);

    (*env)->ReleaseStringUTFChars(env, media_path, in_path);
    (*env)->ReleaseStringUTFChars(env, output_path, out_path);
    return JNI_TRUE;
}

/**
 * Converts any audio or video file's audio track to MP3 (via bundled libmp3lame)
 * or M4A/AAC, WAV, FLAC, OGG, or OPUS (via bundled FFmpeg native encoders).
 * Supports determinate progress and cooperative cancellation.
 */
JNIEXPORT jboolean JNICALL
Java_za_kilowatch_ultimatefilemanager_media_FFmpegMediaHelper_nativeConvertAudio(
    JNIEnv *env, jobject thiz,
    jstring media_path, jstring output_path,
    jstring format_str, jint bitrate_kbps, jobject callback
) {
    const char *in_path = (*env)->GetStringUTFChars(env, media_path, NULL);
    const char *out_path = (*env)->GetStringUTFChars(env, output_path, NULL);
    const char *fmt = (*env)->GetStringUTFChars(env, format_str, NULL);
    if (!in_path || !out_path || !fmt) {
        if (in_path) (*env)->ReleaseStringUTFChars(env, media_path, in_path);
        if (out_path) (*env)->ReleaseStringUTFChars(env, output_path, out_path);
        if (fmt) (*env)->ReleaseStringUTFChars(env, format_str, fmt);
        return JNI_FALSE;
    }

    NativeProgressBridge bridge;
    native_bridge_init(&bridge, env, callback);

    AVFormatContext *in_ctx = NULL;
    if (avformat_open_input(&in_ctx, in_path, NULL, NULL) < 0 ||
        avformat_find_stream_info(in_ctx, NULL) < 0) {
        if (in_ctx) avformat_close_input(&in_ctx);
        (*env)->ReleaseStringUTFChars(env, media_path, in_path);
        (*env)->ReleaseStringUTFChars(env, output_path, out_path);
        (*env)->ReleaseStringUTFChars(env, format_str, fmt);
        return JNI_FALSE;
    }

    int audio_idx = av_find_best_stream(in_ctx, AVMEDIA_TYPE_AUDIO, -1, -1, NULL, 0);
    if (audio_idx < 0) {
        avformat_close_input(&in_ctx);
        (*env)->ReleaseStringUTFChars(env, media_path, in_path);
        (*env)->ReleaseStringUTFChars(env, output_path, out_path);
        (*env)->ReleaseStringUTFChars(env, format_str, fmt);
        return JNI_FALSE;
    }

    AVStream *in_stream = in_ctx->streams[audio_idx];
    const AVCodec *dec = avcodec_find_decoder(in_stream->codecpar->codec_id);
    AVCodecContext *dec_ctx = dec ? avcodec_alloc_context3(dec) : NULL;
    if (!dec_ctx || avcodec_parameters_to_context(dec_ctx, in_stream->codecpar) < 0 ||
        avcodec_open2(dec_ctx, dec, NULL) < 0) {
        if (dec_ctx) avcodec_free_context(&dec_ctx);
        avformat_close_input(&in_ctx);
        (*env)->ReleaseStringUTFChars(env, media_path, in_path);
        (*env)->ReleaseStringUTFChars(env, output_path, out_path);
        (*env)->ReleaseStringUTFChars(env, format_str, fmt);
        return JNI_FALSE;
    }

    int64_t total_us = in_ctx->duration > 0 ? in_ctx->duration : 0;
    int is_mp3 = (strcasecmp(fmt, "mp3") == 0);
    int br = bitrate_kbps > 0 ? bitrate_kbps : 192;
    jboolean ok = JNI_FALSE;

    if (is_mp3) {
        // â”€â”€ MP3 path via bundled libmp3lame â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€
        FILE *fp = fopen(out_path, "wb");
        lame_global_flags *gfp = fp ? lame_init() : NULL;
        if (fp && gfp) {
            int out_sr = dec_ctx->sample_rate > 0 ? dec_ctx->sample_rate : 44100;
            if (out_sr > 48000) out_sr = 48000;
            lame_set_num_channels(gfp, 2);
            lame_set_in_samplerate(gfp, out_sr);
            lame_set_brate(gfp, br);
            lame_set_mode(gfp, JOINT_STEREO);
            lame_set_quality(gfp, 2);

            if (lame_init_params(gfp) >= 0) {
                SwrContext *swr = NULL;
                AVChannelLayout out_ch = AV_CHANNEL_LAYOUT_STEREO;
                AVChannelLayout in_ch;
                if (dec_ctx->ch_layout.nb_channels > 0) {
                    av_channel_layout_copy(&in_ch, &dec_ctx->ch_layout);
                } else {
                    av_channel_layout_default(&in_ch, 2);
                }
                if (swr_alloc_set_opts2(&swr, &out_ch, AV_SAMPLE_FMT_S16, out_sr,
                                        &in_ch, dec_ctx->sample_fmt, dec_ctx->sample_rate, 0, NULL) >= 0 &&
                    swr_init(swr) >= 0) {
                    AVPacket *pkt = av_packet_alloc();
                    AVFrame *frame = av_frame_alloc();
                    unsigned char mp3buf[32768];
                    int cancelled = 0;

                    while (av_read_frame(in_ctx, pkt) >= 0) {
                        if (native_bridge_is_cancelled(&bridge)) { cancelled = 1; av_packet_unref(pkt); break; }
                        if (pkt->stream_index == audio_idx) {
                            if (total_us > 0 && pkt->pts != AV_NOPTS_VALUE) {
                                int64_t cur_us = av_rescale_q(pkt->pts, in_stream->time_base, AV_TIME_BASE_Q);
                                native_bridge_report_progress(&bridge, (int)((cur_us * 100) / total_us));
                            }
                            if (avcodec_send_packet(dec_ctx, pkt) >= 0) {
                                while (avcodec_receive_frame(dec_ctx, frame) >= 0) {
                                    int est = swr_get_out_samples(swr, frame->nb_samples);
                                    if (est >= 0) {
                                        int max_out = est + 64;
                                        int16_t *pcm = (int16_t *)malloc((size_t)max_out * 2 * sizeof(int16_t));
                                        if (pcm) {
                                            uint8_t *out_planes[1] = { (uint8_t *)pcm };
                                            int n = swr_convert(swr, out_planes, max_out,
                                                                (const uint8_t **)frame->extended_data, frame->nb_samples);
                                            if (n > 0) {
                                                size_t req_buf = (size_t)n * 5 / 4 + 7200;
                                                unsigned char *dyn_buf = req_buf > sizeof(mp3buf) ? (unsigned char *)malloc(req_buf) : mp3buf;
                                                size_t buf_sz = req_buf > sizeof(mp3buf) ? req_buf : sizeof(mp3buf);
                                                if (dyn_buf) {
                                                    int written = lame_encode_buffer_interleaved(gfp, pcm, n, dyn_buf, (int)buf_sz);
                                                    if (written > 0) fwrite(dyn_buf, 1, (size_t)written, fp);
                                                    if (dyn_buf != mp3buf) free(dyn_buf);
                                                }
                                            }
                                            free(pcm);
                                        }
                                    }
                                    av_frame_unref(frame);
                                }
                            }
                        }
                        av_packet_unref(pkt);
                    }
                    if (!cancelled) {
                        int flush = lame_encode_flush(gfp, mp3buf, sizeof(mp3buf));
                        if (flush > 0) fwrite(mp3buf, 1, (size_t)flush, fp);
                        native_bridge_report_progress(&bridge, 100);
                        ok = JNI_TRUE;
                    }
                    av_frame_free(&frame);
                    av_packet_free(&pkt);
                }
                if (swr) swr_free(&swr);
                av_channel_layout_uninit(&in_ch);
                av_channel_layout_uninit(&out_ch);
            }
        }
        if (gfp) lame_close(gfp);
        if (fp) fclose(fp);
    } else {
        // â”€â”€ Native FFmpeg audio encoder path (M4A/AAC, WAV, FLAC, OGG, OPUS) â”€â”€
        enum AVCodecID codec_id = AV_CODEC_ID_AAC;
        const char *mux_name = "ipod";
        enum AVSampleFormat enc_fmt = AV_SAMPLE_FMT_FLTP;
        int out_sr = dec_ctx->sample_rate > 0 ? dec_ctx->sample_rate : 44100;

        if (strcasecmp(fmt, "wav") == 0) {
            codec_id = AV_CODEC_ID_PCM_S16LE; mux_name = "wav"; enc_fmt = AV_SAMPLE_FMT_S16;
        } else if (strcasecmp(fmt, "flac") == 0) {
            codec_id = AV_CODEC_ID_FLAC; mux_name = "flac"; enc_fmt = AV_SAMPLE_FMT_S16;
        } else if (strcasecmp(fmt, "ogg") == 0) {
            codec_id = AV_CODEC_ID_VORBIS; mux_name = "ogg"; enc_fmt = AV_SAMPLE_FMT_FLTP;
        } else if (strcasecmp(fmt, "opus") == 0) {
            codec_id = AV_CODEC_ID_OPUS; mux_name = "ogg"; enc_fmt = AV_SAMPLE_FMT_FLT; out_sr = 48000;
        }

        const AVCodec *enc = avcodec_find_encoder(codec_id);
        AVFormatContext *out_ctx = NULL;
        AVCodecContext *enc_ctx = enc ? avcodec_alloc_context3(enc) : NULL;
        if (enc_ctx && avformat_alloc_output_context2(&out_ctx, NULL, mux_name, out_path) >= 0) {
            enc_ctx->sample_rate = out_sr;
            av_channel_layout_default(&enc_ctx->ch_layout, 2);
            enc_ctx->sample_fmt = enc_fmt;
            if (codec_id != AV_CODEC_ID_PCM_S16LE && codec_id != AV_CODEC_ID_FLAC) {
                enc_ctx->bit_rate = (int64_t)br * 1000;
            }
            if (codec_id == AV_CODEC_ID_VORBIS) {
                enc_ctx->strict_std_compliance = FF_COMPLIANCE_EXPERIMENTAL;
            }
            if (out_ctx->oformat->flags & AVFMT_GLOBALHEADER) {
                enc_ctx->flags |= AV_CODEC_FLAG_GLOBAL_HEADER;
            }
            AVStream *out_st = avformat_new_stream(out_ctx, NULL);
            if (out_st && avcodec_open2(enc_ctx, enc, NULL) >= 0 &&
                avcodec_parameters_from_context(out_st->codecpar, enc_ctx) >= 0 &&
                avio_open(&out_ctx->pb, out_path, AVIO_FLAG_WRITE) >= 0 &&
                avformat_write_header(out_ctx, NULL) >= 0) {

                SwrContext *swr = NULL;
                AVChannelLayout in_ch;
                if (dec_ctx->ch_layout.nb_channels > 0) av_channel_layout_copy(&in_ch, &dec_ctx->ch_layout);
                else av_channel_layout_default(&in_ch, 2);

                if (swr_alloc_set_opts2(&swr, &enc_ctx->ch_layout, enc_ctx->sample_fmt, enc_ctx->sample_rate,
                                        &in_ch, dec_ctx->sample_fmt, dec_ctx->sample_rate, 0, NULL) >= 0 &&
                    swr_init(swr) >= 0) {
                    int frame_size = enc_ctx->frame_size > 0 ? enc_ctx->frame_size : 1024;
                    AVAudioFifo *fifo = av_audio_fifo_alloc(enc_ctx->sample_fmt, 2, frame_size * 4);
                    AVPacket *pkt = av_packet_alloc();
                    AVPacket *out_pkt = av_packet_alloc();
                    AVFrame *in_f = av_frame_alloc();
                    AVFrame *out_f = av_frame_alloc();
                    int64_t next_pts = 0;
                    int cancelled = (!fifo || !pkt || !out_pkt || !in_f || !out_f) ? 1 : 0;

                    while (!cancelled && av_read_frame(in_ctx, pkt) >= 0) {
                        if (native_bridge_is_cancelled(&bridge)) { cancelled = 1; av_packet_unref(pkt); break; }
                        if (pkt->stream_index == audio_idx) {
                            if (total_us > 0 && pkt->pts != AV_NOPTS_VALUE) {
                                int64_t cur_us = av_rescale_q(pkt->pts, in_stream->time_base, AV_TIME_BASE_Q);
                                native_bridge_report_progress(&bridge, (int)((cur_us * 100) / total_us));
                            }
                            if (avcodec_send_packet(dec_ctx, pkt) >= 0) {
                                while (avcodec_receive_frame(dec_ctx, in_f) >= 0) {
                                    int max_out = swr_get_out_samples(swr, in_f->nb_samples) + 64;
                                    uint8_t **conv = NULL;
                                    if (av_samples_alloc_array_and_samples(&conv, NULL, 2, max_out, enc_ctx->sample_fmt, 0) >= 0) {
                                        int n = swr_convert(swr, conv, max_out, (const uint8_t **)in_f->extended_data, in_f->nb_samples);
                                        if (n > 0) av_audio_fifo_write(fifo, (void **)conv, n);
                                        av_freep(&conv[0]);
                                        av_freep(&conv);
                                    }
                                    while (av_audio_fifo_size(fifo) >= frame_size) {
                                        out_f->nb_samples = frame_size;
                                        av_channel_layout_copy(&out_f->ch_layout, &enc_ctx->ch_layout);
                                        out_f->format = enc_ctx->sample_fmt;
                                        out_f->sample_rate = enc_ctx->sample_rate;
                                        if (av_frame_get_buffer(out_f, 0) >= 0) {
                                            av_audio_fifo_read(fifo, (void **)out_f->data, frame_size);
                                            out_f->pts = next_pts;
                                            next_pts += frame_size;
                                            if (avcodec_send_frame(enc_ctx, out_f) >= 0) {
                                                while (avcodec_receive_packet(enc_ctx, out_pkt) >= 0) {
                                                    out_pkt->stream_index = out_st->index;
                                                    av_packet_rescale_ts(out_pkt, enc_ctx->time_base, out_st->time_base);
                                                    av_interleaved_write_frame(out_ctx, out_pkt);
                                                    av_packet_unref(out_pkt);
                                                }
                                            }
                                        }
                                        av_frame_unref(out_f);
                                    }
                                    av_frame_unref(in_f);
                                }
                            }
                        }
                        av_packet_unref(pkt);
                    }
                    if (!cancelled) {
                        avcodec_send_frame(enc_ctx, NULL);
                        while (avcodec_receive_packet(enc_ctx, out_pkt) >= 0) {
                            out_pkt->stream_index = out_st->index;
                            av_packet_rescale_ts(out_pkt, enc_ctx->time_base, out_st->time_base);
                            av_interleaved_write_frame(out_ctx, out_pkt);
                            av_packet_unref(out_pkt);
                        }
                        av_write_trailer(out_ctx);
                        native_bridge_report_progress(&bridge, 100);
                        ok = JNI_TRUE;
                    }
                    av_frame_free(&out_f);
                    av_frame_free(&in_f);
                    av_packet_free(&out_pkt);
                    av_packet_free(&pkt);
                    if (fifo) av_audio_fifo_free(fifo);
                }
                if (swr) swr_free(&swr);
                av_channel_layout_uninit(&in_ch);
            }
            if (out_ctx->pb) avio_closep(&out_ctx->pb);
            avformat_free_context(out_ctx);
        }
        if (enc_ctx) avcodec_free_context(&enc_ctx);
    }

    avcodec_free_context(&dec_ctx);
    avformat_close_input(&in_ctx);
    (*env)->ReleaseStringUTFChars(env, media_path, in_path);
    (*env)->ReleaseStringUTFChars(env, output_path, out_path);
    (*env)->ReleaseStringUTFChars(env, format_str, fmt);
    return ok;
}

/* â”€â”€ Helper: encode an AVFrame into an AAC/M4A output stream â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€ */
static void encode_audio_frame_to_out(
    AVCodecContext *enc_ctx, AVFormatContext *out_ctx, AVStream *out_st,
    AVFrame *frame, AVPacket *out_pkt
) {
    if (avcodec_send_frame(enc_ctx, frame) >= 0) {
        while (avcodec_receive_packet(enc_ctx, out_pkt) >= 0) {
            out_pkt->stream_index = out_st->index;
            av_packet_rescale_ts(out_pkt, enc_ctx->time_base, out_st->time_base);
            av_interleaved_write_frame(out_ctx, out_pkt);
            av_packet_unref(out_pkt);
        }
    }
}

/* â”€â”€ 1. Trim Video / Cut Audio (lossless remux range) â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€ */
static int write_header_faststart(AVFormatContext *out_ctx) {
    AVDictionary *opts = NULL;
    av_dict_set(&opts, "movflags", "+faststart", 0);
    int ret = avformat_write_header(out_ctx, &opts);
    av_dict_free(&opts);
    return ret;
}

JNIEXPORT jboolean JNICALL
Java_za_kilowatch_ultimatefilemanager_media_FFmpegMediaHelper_nativeTrimMedia(
    JNIEnv *env, jobject thiz,
    jstring media_path, jstring output_path,
    jdouble start_sec, jdouble end_sec, jboolean drop_audio, jobject callback
) {
    const char *in_path = (*env)->GetStringUTFChars(env, media_path, NULL);
    const char *out_path = (*env)->GetStringUTFChars(env, output_path, NULL);
    if (!in_path || !out_path) {
        if (in_path) (*env)->ReleaseStringUTFChars(env, media_path, in_path);
        if (out_path) (*env)->ReleaseStringUTFChars(env, output_path, out_path);
        return JNI_FALSE;
    }

    NativeProgressBridge bridge;
    native_bridge_init(&bridge, env, callback);

    AVFormatContext *in_ctx = NULL, *out_ctx = NULL;
    if (avformat_open_input(&in_ctx, in_path, NULL, NULL) < 0 ||
        avformat_find_stream_info(in_ctx, NULL) < 0) {
        if (in_ctx) avformat_close_input(&in_ctx);
        (*env)->ReleaseStringUTFChars(env, media_path, in_path);
        (*env)->ReleaseStringUTFChars(env, output_path, out_path);
        return JNI_FALSE;
    }

    if (avformat_alloc_output_context2(&out_ctx, NULL, NULL, out_path) < 0 || !out_ctx) {
        avformat_close_input(&in_ctx);
        (*env)->ReleaseStringUTFChars(env, media_path, in_path);
        (*env)->ReleaseStringUTFChars(env, output_path, out_path);
        return JNI_FALSE;
    }

    int *stream_map = (int *)calloc(in_ctx->nb_streams, sizeof(int));
    int64_t *first_dts = (int64_t *)malloc(in_ctx->nb_streams * sizeof(int64_t));
    if (!stream_map || !first_dts) {
        free(stream_map);
        free(first_dts);
        avformat_free_context(out_ctx);
        avformat_close_input(&in_ctx);
        (*env)->ReleaseStringUTFChars(env, media_path, in_path);
        (*env)->ReleaseStringUTFChars(env, output_path, out_path);
        return JNI_FALSE;
    }
    for (unsigned i = 0; i < in_ctx->nb_streams; i++) {
        stream_map[i] = -1;
        first_dts[i] = AV_NOPTS_VALUE;
        AVStream *in_st = in_ctx->streams[i];
        enum AVMediaType mt = in_st->codecpar->codec_type;
        if (mt == AVMEDIA_TYPE_VIDEO || (mt == AVMEDIA_TYPE_AUDIO && !drop_audio)) {
            AVStream *out_st = avformat_new_stream(out_ctx, NULL);
            if (out_st) {
                avcodec_parameters_copy(out_st->codecpar, in_st->codecpar);
                out_st->codecpar->codec_tag = 0;
                stream_map[i] = out_st->index;
            }
        }
    }

    jboolean ok = JNI_FALSE;
    if (avio_open(&out_ctx->pb, out_path, AVIO_FLAG_WRITE) >= 0 &&
        avformat_write_header(out_ctx, NULL) >= 0) {
        if (start_sec > 0.0) {
            av_seek_frame(in_ctx, -1, (int64_t)(start_sec * AV_TIME_BASE), AVSEEK_FLAG_BACKWARD);
        }
        double total_dur = (end_sec > start_sec) ? (end_sec - start_sec)
            : (in_ctx->duration > 0 ? (double)in_ctx->duration / AV_TIME_BASE : 1.0);
        if (total_dur <= 0.0) total_dur = 1.0;

        AVPacket *pkt = av_packet_alloc();
        int cancelled = 0;
        while (av_read_frame(in_ctx, pkt) >= 0) {
            if (native_bridge_is_cancelled(&bridge)) { cancelled = 1; av_packet_unref(pkt); break; }
            int out_idx = stream_map[pkt->stream_index];
            if (out_idx >= 0) {
                AVStream *in_st = in_ctx->streams[pkt->stream_index];
                AVStream *out_st = out_ctx->streams[out_idx];
                int64_t raw_ts = (pkt->pts != AV_NOPTS_VALUE) ? pkt->pts : pkt->dts;
                double sec = (raw_ts != AV_NOPTS_VALUE) ? raw_ts * av_q2d(in_st->time_base) : start_sec;
                if (end_sec > start_sec && sec > end_sec + 1.0) {
                    av_packet_unref(pkt);
                    break;
                }
                if (end_sec > start_sec && sec > end_sec) {
                    av_packet_unref(pkt);
                    continue;
                }
                if (sec < start_sec - 0.5) {
                    av_packet_unref(pkt);
                    continue;
                }
                if (first_dts[pkt->stream_index] == AV_NOPTS_VALUE) {
                    first_dts[pkt->stream_index] = (pkt->dts != AV_NOPTS_VALUE) ? pkt->dts : (pkt->pts != AV_NOPTS_VALUE ? pkt->pts : 0);
                }
                int64_t base = first_dts[pkt->stream_index];
                if (pkt->pts != AV_NOPTS_VALUE) pkt->pts = pkt->pts >= base ? pkt->pts - base : 0;
                if (pkt->dts != AV_NOPTS_VALUE) pkt->dts = pkt->dts >= base ? pkt->dts - base : 0;
                if (pkt->pts != AV_NOPTS_VALUE && pkt->dts != AV_NOPTS_VALUE && pkt->pts < pkt->dts) pkt->pts = pkt->dts;
                pkt->stream_index = out_idx;
                pkt->pos = -1;
                av_packet_rescale_ts(pkt, in_st->time_base, out_st->time_base);
                av_interleaved_write_frame(out_ctx, pkt);

                int pct = (int)(((sec - start_sec) * 100.0) / total_dur);
                native_bridge_report_progress(&bridge, pct);
            }
            av_packet_unref(pkt);
        }
        av_packet_free(&pkt);
        if (!cancelled) {
            av_write_trailer(out_ctx);
            native_bridge_report_progress(&bridge, 100);
            ok = JNI_TRUE;
        }
    }

    if (out_ctx->pb) avio_closep(&out_ctx->pb);
    free(stream_map);
    free(first_dts);
    avformat_free_context(out_ctx);
    avformat_close_input(&in_ctx);
    (*env)->ReleaseStringUTFChars(env, media_path, in_path);
    (*env)->ReleaseStringUTFChars(env, output_path, out_path);
    return ok;
}

/* â”€â”€ 2. Join Videos (sequential stream-copy concat with PTS offset) â”€â”€â”€â”€â”€â”€â”€ */
JNIEXPORT jboolean JNICALL
Java_za_kilowatch_ultimatefilemanager_media_FFmpegMediaHelper_nativeJoinVideos(
    JNIEnv *env, jobject thiz,
    jobjectArray input_paths, jstring output_path, jobject callback
) {
    jsize count = (*env)->GetArrayLength(env, input_paths);
    if (count < 2) return JNI_FALSE;
    const char *out_path = (*env)->GetStringUTFChars(env, output_path, NULL);
    if (!out_path) return JNI_FALSE;

    NativeProgressBridge bridge;
    native_bridge_init(&bridge, env, callback);

    AVFormatContext *out_ctx = NULL;
    if (avformat_alloc_output_context2(&out_ctx, NULL, "mp4", out_path) < 0 || !out_ctx) {
        (*env)->ReleaseStringUTFChars(env, output_path, out_path);
        return JNI_FALSE;
    }

    int out_v_idx = -1, out_a_idx = -1;
    int64_t v_pts_offset = 0, a_pts_offset = 0;
    int header_written = 0;
    int cancelled = 0;
    jboolean ok = JNI_FALSE;

    for (jsize i = 0; i < count; i++) {
        if (native_bridge_is_cancelled(&bridge)) { cancelled = 1; break; }
        jstring jpath = (jstring)(*env)->GetObjectArrayElement(env, input_paths, i);
        if (!jpath) continue;
        const char *in_path = (*env)->GetStringUTFChars(env, jpath, NULL);
        if (!in_path) { (*env)->DeleteLocalRef(env, jpath); continue; }
        AVFormatContext *in_ctx = NULL;

        if (avformat_open_input(&in_ctx, in_path, NULL, NULL) == 0) {
            if (avformat_find_stream_info(in_ctx, NULL) >= 0) {
            int in_v = av_find_best_stream(in_ctx, AVMEDIA_TYPE_VIDEO, -1, -1, NULL, 0);
            int in_a = av_find_best_stream(in_ctx, AVMEDIA_TYPE_AUDIO, -1, -1, NULL, 0);

            if (!header_written) {
                if (in_v >= 0) {
                    AVStream *st = avformat_new_stream(out_ctx, NULL);
                    if (st) {
                        avcodec_parameters_copy(st->codecpar, in_ctx->streams[in_v]->codecpar);
                        st->codecpar->codec_tag = 0;
                        out_v_idx = st->index;
                    }
                }
                if (in_a >= 0) {
                    AVStream *st = avformat_new_stream(out_ctx, NULL);
                    if (st) {
                        avcodec_parameters_copy(st->codecpar, in_ctx->streams[in_a]->codecpar);
                        st->codecpar->codec_tag = 0;
                        out_a_idx = st->index;
                    }
                }
                if (avio_open(&out_ctx->pb, out_path, AVIO_FLAG_WRITE) >= 0 &&
                    write_header_faststart(out_ctx) >= 0) {
                    header_written = 1;
                }
            }

            if (header_written) {
                AVPacket *pkt = av_packet_alloc();
                int64_t max_v_pts = 0, max_a_pts = 0;
                while (av_read_frame(in_ctx, pkt) >= 0) {
                    if (native_bridge_is_cancelled(&bridge)) { cancelled = 1; av_packet_unref(pkt); break; }
                    int target_idx = -1;
                    int64_t offset = 0;
                    if (pkt->stream_index == in_v && out_v_idx >= 0) {
                        target_idx = out_v_idx; offset = v_pts_offset;
                    } else if (pkt->stream_index == in_a && out_a_idx >= 0) {
                        target_idx = out_a_idx; offset = a_pts_offset;
                    }
                    if (target_idx >= 0) {
                        AVStream *in_st = in_ctx->streams[pkt->stream_index];
                        AVStream *out_st = out_ctx->streams[target_idx];
                        av_packet_rescale_ts(pkt, in_st->time_base, out_st->time_base);
                        if (pkt->pts != AV_NOPTS_VALUE) pkt->pts += offset;
                        if (pkt->dts != AV_NOPTS_VALUE) pkt->dts += offset;
                        if (pkt->pts != AV_NOPTS_VALUE && pkt->dts != AV_NOPTS_VALUE && pkt->pts < pkt->dts) pkt->pts = pkt->dts;
                        int64_t end_pts = (pkt->pts != AV_NOPTS_VALUE ? pkt->pts : 0) + (pkt->duration > 0 ? pkt->duration : 1);
                        if (target_idx == out_v_idx && end_pts > max_v_pts) max_v_pts = end_pts;
                        if (target_idx == out_a_idx && end_pts > max_a_pts) max_a_pts = end_pts;
                        pkt->stream_index = target_idx;
                        pkt->pos = -1;
                        av_interleaved_write_frame(out_ctx, pkt);
                    }
                    av_packet_unref(pkt);
                }
                av_packet_free(&pkt);
                if (max_v_pts > v_pts_offset) v_pts_offset = max_v_pts;
                if (max_a_pts > a_pts_offset) a_pts_offset = max_a_pts;
            }
            }
            avformat_close_input(&in_ctx);
        }
        (*env)->ReleaseStringUTFChars(env, jpath, in_path);
        (*env)->DeleteLocalRef(env, jpath);
        native_bridge_report_progress(&bridge, ((i + 1) * 100) / count);
    }

    if (header_written && !cancelled) {
        av_write_trailer(out_ctx);
        ok = JNI_TRUE;
    }
    if (out_ctx->pb) avio_closep(&out_ctx->pb);
    avformat_free_context(out_ctx);
    (*env)->ReleaseStringUTFChars(env, output_path, out_path);
    return ok;
}

/* â”€â”€ 3. Transform Video via libavfilter (Crop, Rotate, Speed) â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€ */
JNIEXPORT jboolean JNICALL
Java_za_kilowatch_ultimatefilemanager_media_FFmpegMediaHelper_nativeTransformVideo(
    JNIEnv *env, jobject thiz,
    jstring media_path, jstring output_path,
    jstring vfilter_str, jboolean mute_audio, jobject callback
) {
    const char *in_path = (*env)->GetStringUTFChars(env, media_path, NULL);
    const char *out_path = (*env)->GetStringUTFChars(env, output_path, NULL);
    const char *vfilter = (*env)->GetStringUTFChars(env, vfilter_str, NULL);
    if (!in_path || !out_path || !vfilter) {
        if (in_path) (*env)->ReleaseStringUTFChars(env, media_path, in_path);
        if (out_path) (*env)->ReleaseStringUTFChars(env, output_path, out_path);
        if (vfilter) (*env)->ReleaseStringUTFChars(env, vfilter_str, vfilter);
        return JNI_FALSE;
    }

    NativeProgressBridge bridge;
    native_bridge_init(&bridge, env, callback);

    AVFormatContext *in_ctx = NULL, *out_ctx = NULL;
    if (avformat_open_input(&in_ctx, in_path, NULL, NULL) < 0 ||
        avformat_find_stream_info(in_ctx, NULL) < 0) {
        if (in_ctx) avformat_close_input(&in_ctx);
        (*env)->ReleaseStringUTFChars(env, media_path, in_path);
        (*env)->ReleaseStringUTFChars(env, output_path, out_path);
        (*env)->ReleaseStringUTFChars(env, vfilter_str, vfilter);
        return JNI_FALSE;
    }

    int v_idx = av_find_best_stream(in_ctx, AVMEDIA_TYPE_VIDEO, -1, -1, NULL, 0);
    int a_idx = mute_audio ? -1 : av_find_best_stream(in_ctx, AVMEDIA_TYPE_AUDIO, -1, -1, NULL, 0);
    if (v_idx < 0) {
        avformat_close_input(&in_ctx);
        (*env)->ReleaseStringUTFChars(env, media_path, in_path);
        (*env)->ReleaseStringUTFChars(env, output_path, out_path);
        (*env)->ReleaseStringUTFChars(env, vfilter_str, vfilter);
        return JNI_FALSE;
    }

    AVStream *in_v = in_ctx->streams[v_idx];
    const AVCodec *dec = avcodec_find_decoder(in_v->codecpar->codec_id);
    AVCodecContext *dec_ctx = dec ? avcodec_alloc_context3(dec) : NULL;
    jboolean ok = JNI_FALSE;

    if (dec_ctx && avcodec_parameters_to_context(dec_ctx, in_v->codecpar) >= 0 &&
        avcodec_open2(dec_ctx, dec, NULL) >= 0) {

        AVFilterGraph *graph = avfilter_graph_alloc();
        AVFilterContext *src_ctx = NULL, *sink_ctx = NULL;
        char args[256];
        snprintf(args, sizeof(args),
                 "video_size=%dx%d:pix_fmt=%d:time_base=%d/%d:pixel_aspect=%d/%d",
                 dec_ctx->width, dec_ctx->height, dec_ctx->pix_fmt,
                 in_v->time_base.num, in_v->time_base.den,
                 dec_ctx->sample_aspect_ratio.num > 0 ? dec_ctx->sample_aspect_ratio.num : 1,
                 dec_ctx->sample_aspect_ratio.den > 0 ? dec_ctx->sample_aspect_ratio.den : 1);

        AVFilterInOut *outputs = avfilter_inout_alloc();
        AVFilterInOut *inputs = avfilter_inout_alloc();

        if (graph && outputs && inputs &&
            avfilter_graph_create_filter(&src_ctx, avfilter_get_by_name("buffer"), "in", args, NULL, graph) >= 0 &&
            avfilter_graph_create_filter(&sink_ctx, avfilter_get_by_name("buffersink"), "out", NULL, NULL, graph) >= 0) {
            outputs->name = av_strdup("in");
            outputs->filter_ctx = src_ctx;
            outputs->pad_idx = 0;
            outputs->next = NULL;

            inputs->name = av_strdup("out");
            inputs->filter_ctx = sink_ctx;
            inputs->pad_idx = 0;
            inputs->next = NULL;

            if (avfilter_graph_parse_ptr(graph, vfilter, &inputs, &outputs, NULL) >= 0 &&
                avfilter_graph_config(graph, NULL) >= 0) {

                int out_w = av_buffersink_get_w(sink_ctx) & ~1;
                int out_h = av_buffersink_get_h(sink_ctx) & ~1;
                if (out_w < 2) out_w = 2;
                if (out_h < 2) out_h = 2;

                const AVCodec *enc = avcodec_find_encoder_by_name("h264_mediacodec");
                if (!enc) enc = avcodec_find_encoder(AV_CODEC_ID_MPEG4);
                AVCodecContext *enc_ctx = enc ? avcodec_alloc_context3(enc) : NULL;

                if (enc_ctx && avformat_alloc_output_context2(&out_ctx, NULL, "mp4", out_path) >= 0) {
                    enc_ctx->width = out_w;
                    enc_ctx->height = out_h;
                    enc_ctx->pix_fmt = AV_PIX_FMT_YUV420P;
                    enc_ctx->time_base = (AVRational){1, 30};
                    enc_ctx->framerate = (AVRational){30, 1};
                    enc_ctx->bit_rate = 4000000;
                    if (out_ctx->oformat->flags & AVFMT_GLOBALHEADER) {
                        enc_ctx->flags |= AV_CODEC_FLAG_GLOBAL_HEADER;
                    }
                    if (avcodec_open2(enc_ctx, enc, NULL) < 0) {
                        // Fallback to software MPEG4 if MediaCodec rejects parameters
                        avcodec_free_context(&enc_ctx);
                        enc = avcodec_find_encoder(AV_CODEC_ID_MPEG4);
                        enc_ctx = enc ? avcodec_alloc_context3(enc) : NULL;
                        if (enc_ctx) {
                            enc_ctx->width = out_w;
                            enc_ctx->height = out_h;
                            enc_ctx->pix_fmt = AV_PIX_FMT_YUV420P;
                            enc_ctx->time_base = (AVRational){1, 30};
                            enc_ctx->framerate = (AVRational){30, 1};
                            enc_ctx->bit_rate = 4000000;
                            if (out_ctx->oformat->flags & AVFMT_GLOBALHEADER) enc_ctx->flags |= AV_CODEC_FLAG_GLOBAL_HEADER;
                            if (avcodec_open2(enc_ctx, enc, NULL) < 0) avcodec_free_context(&enc_ctx);
                        }
                    }

                    if (enc_ctx) {
                        AVStream *out_v = avformat_new_stream(out_ctx, NULL);
                        if (out_v) {
                            avcodec_parameters_from_context(out_v->codecpar, enc_ctx);
                            out_v->time_base = enc_ctx->time_base;
                        }

                        AVStream *out_a = NULL;
                        if (a_idx >= 0) {
                            out_a = avformat_new_stream(out_ctx, NULL);
                            if (out_a) {
                                avcodec_parameters_copy(out_a->codecpar, in_ctx->streams[a_idx]->codecpar);
                                out_a->codecpar->codec_tag = 0;
                            }
                        }

                        if (out_v && avio_open(&out_ctx->pb, out_path, AVIO_FLAG_WRITE) >= 0 &&
                            write_header_faststart(out_ctx) >= 0) {
                            struct SwsContext *sws = NULL;
                            AVPacket *pkt = av_packet_alloc();
                            AVPacket *out_pkt = av_packet_alloc();
                            AVFrame *dec_f = av_frame_alloc();
                            AVFrame *filt_f = av_frame_alloc();
                            AVFrame *yuv_f = av_frame_alloc();
                            yuv_f->format = AV_PIX_FMT_YUV420P;
                            yuv_f->width = out_w;
                            yuv_f->height = out_h;
                            int buf_ok = (av_frame_get_buffer(yuv_f, 32) >= 0);

                            int64_t total_us = in_ctx->duration > 0 ? in_ctx->duration : 0;
                            int64_t frame_pts = 0;
                            int cancelled = buf_ok ? 0 : 1;

                            while (!cancelled && av_read_frame(in_ctx, pkt) >= 0) {
                                if (native_bridge_is_cancelled(&bridge)) { cancelled = 1; av_packet_unref(pkt); break; }
                                if (pkt->stream_index == v_idx) {
                                    if (total_us > 0 && pkt->pts != AV_NOPTS_VALUE) {
                                        int64_t cur_us = av_rescale_q(pkt->pts, in_v->time_base, AV_TIME_BASE_Q);
                                        native_bridge_report_progress(&bridge, (int)((cur_us * 100) / total_us));
                                    }
                                    if (avcodec_send_packet(dec_ctx, pkt) >= 0) {
                                        while (avcodec_receive_frame(dec_ctx, dec_f) >= 0) {
                                            if (av_buffersrc_add_frame_flags(src_ctx, dec_f, AV_BUFFERSRC_FLAG_KEEP_REF) >= 0) {
                                                while (av_buffersink_get_frame(sink_ctx, filt_f) >= 0) {
                                                    if (!sws) {
                                                        sws = sws_getContext(filt_f->width, filt_f->height, filt_f->format,
                                                                             out_w, out_h, AV_PIX_FMT_YUV420P, SWS_BILINEAR, NULL, NULL, NULL);
                                                    }
                                                    if (sws) {
                                                        av_frame_make_writable(yuv_f);
                                                        sws_scale(sws, (const uint8_t *const *)filt_f->data, filt_f->linesize,
                                                                  0, filt_f->height, yuv_f->data, yuv_f->linesize);
                                                        yuv_f->pts = frame_pts++;
                                                        if (avcodec_send_frame(enc_ctx, yuv_f) >= 0) {
                                                            while (avcodec_receive_packet(enc_ctx, out_pkt) >= 0) {
                                                                out_pkt->stream_index = out_v->index;
                                                                av_packet_rescale_ts(out_pkt, enc_ctx->time_base, out_v->time_base);
                                                                av_interleaved_write_frame(out_ctx, out_pkt);
                                                                av_packet_unref(out_pkt);
                                                            }
                                                        }
                                                    }
                                                    av_frame_unref(filt_f);
                                                }
                                            }
                                            av_frame_unref(dec_f);
                                        }
                                    }
                                } else if (pkt->stream_index == a_idx && out_a) {
                                    pkt->stream_index = out_a->index;
                                    av_packet_rescale_ts(pkt, in_ctx->streams[a_idx]->time_base, out_a->time_base);
                                    av_interleaved_write_frame(out_ctx, pkt);
                                }
                                av_packet_unref(pkt);
                            }

                            if (!cancelled) {
                                avcodec_send_frame(enc_ctx, NULL);
                                while (avcodec_receive_packet(enc_ctx, out_pkt) >= 0) {
                                    out_pkt->stream_index = out_v->index;
                                    av_packet_rescale_ts(out_pkt, enc_ctx->time_base, out_v->time_base);
                                    av_interleaved_write_frame(out_ctx, out_pkt);
                                    av_packet_unref(out_pkt);
                                }
                                av_write_trailer(out_ctx);
                                native_bridge_report_progress(&bridge, 100);
                                ok = JNI_TRUE;
                            }
                            if (sws) sws_freeContext(sws);
                            av_frame_free(&yuv_f);
                            av_frame_free(&filt_f);
                            av_frame_free(&dec_f);
                            av_packet_free(&out_pkt);
                            av_packet_free(&pkt);
                        }
                        avcodec_free_context(&enc_ctx);
                    }
                    if (out_ctx->pb) avio_closep(&out_ctx->pb);
                    avformat_free_context(out_ctx);
                } else if (enc_ctx) {
                    avcodec_free_context(&enc_ctx);
                }
            }
        }
        avfilter_inout_free(&inputs);
        avfilter_inout_free(&outputs);
        avfilter_graph_free(&graph);
    }

    if (dec_ctx) avcodec_free_context(&dec_ctx);
    avformat_close_input(&in_ctx);
    (*env)->ReleaseStringUTFChars(env, media_path, in_path);
    (*env)->ReleaseStringUTFChars(env, output_path, out_path);
    (*env)->ReleaseStringUTFChars(env, vfilter_str, vfilter);
    return ok;
}

/* â”€â”€ 4. Video to GIF via libavfilter + ff_gif_encoder â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€ */
JNIEXPORT jboolean JNICALL
Java_za_kilowatch_ultimatefilemanager_media_FFmpegMediaHelper_nativeVideoToGif(
    JNIEnv *env, jobject thiz,
    jstring media_path, jstring output_path,
    jdouble start_sec, jdouble end_sec, jint fps, jint target_w, jobject callback
) {
    const char *in_path = (*env)->GetStringUTFChars(env, media_path, NULL);
    const char *out_path = (*env)->GetStringUTFChars(env, output_path, NULL);
    if (!in_path || !out_path) {
        if (in_path) (*env)->ReleaseStringUTFChars(env, media_path, in_path);
        if (out_path) (*env)->ReleaseStringUTFChars(env, output_path, out_path);
        return JNI_FALSE;
    }

    NativeProgressBridge bridge;
    native_bridge_init(&bridge, env, callback);

    AVFormatContext *in_ctx = NULL, *out_ctx = NULL;
    if (avformat_open_input(&in_ctx, in_path, NULL, NULL) < 0 ||
        avformat_find_stream_info(in_ctx, NULL) < 0) {
        if (in_ctx) avformat_close_input(&in_ctx);
        (*env)->ReleaseStringUTFChars(env, media_path, in_path);
        (*env)->ReleaseStringUTFChars(env, output_path, out_path);
        return JNI_FALSE;
    }

    int v_idx = av_find_best_stream(in_ctx, AVMEDIA_TYPE_VIDEO, -1, -1, NULL, 0);
    if (v_idx < 0) {
        avformat_close_input(&in_ctx);
        (*env)->ReleaseStringUTFChars(env, media_path, in_path);
        (*env)->ReleaseStringUTFChars(env, output_path, out_path);
        return JNI_FALSE;
    }

    AVStream *in_v = in_ctx->streams[v_idx];
    const AVCodec *dec = avcodec_find_decoder(in_v->codecpar->codec_id);
    AVCodecContext *dec_ctx = dec ? avcodec_alloc_context3(dec) : NULL;
    jboolean ok = JNI_FALSE;

    if (dec_ctx && avcodec_parameters_to_context(dec_ctx, in_v->codecpar) >= 0 &&
        avcodec_open2(dec_ctx, dec, NULL) >= 0) {
        int out_fps = fps > 0 ? fps : 10;
        int out_w = target_w > 0 ? (target_w & ~1) : 480;
        int out_h = (int)((double)dec_ctx->height * out_w / (dec_ctx->width > 0 ? dec_ctx->width : 1)) & ~1;
        if (out_h < 2) out_h = 2;

        const AVCodec *enc = avcodec_find_encoder(AV_CODEC_ID_GIF);
        AVCodecContext *enc_ctx = enc ? avcodec_alloc_context3(enc) : NULL;
        if (enc_ctx && avformat_alloc_output_context2(&out_ctx, NULL, "gif", out_path) >= 0) {
            enc_ctx->width = out_w;
            enc_ctx->height = out_h;
            enc_ctx->pix_fmt = AV_PIX_FMT_RGB8;
            enc_ctx->time_base = (AVRational){1, out_fps};
            AVStream *out_st = avformat_new_stream(out_ctx, NULL);
            if (out_st && avcodec_open2(enc_ctx, enc, NULL) >= 0 &&
                avcodec_parameters_from_context(out_st->codecpar, enc_ctx) >= 0 &&
                avio_open(&out_ctx->pb, out_path, AVIO_FLAG_WRITE) >= 0 &&
                avformat_write_header(out_ctx, NULL) >= 0) {

                if (start_sec > 0.0) {
                    av_seek_frame(in_ctx, -1, (int64_t)(start_sec * AV_TIME_BASE), AVSEEK_FLAG_BACKWARD);
                }
                struct SwsContext *sws = sws_getContext(dec_ctx->width, dec_ctx->height, dec_ctx->pix_fmt,
                                                        out_w, out_h, AV_PIX_FMT_RGB8, SWS_BILINEAR, NULL, NULL, NULL);
                AVPacket *pkt = av_packet_alloc();
                AVPacket *out_pkt = av_packet_alloc();
                AVFrame *dec_f = av_frame_alloc();
                AVFrame *gif_f = av_frame_alloc();
                gif_f->format = AV_PIX_FMT_RGB8;
                gif_f->width = out_w;
                gif_f->height = out_h;
                int buf_ok = (sws != NULL && av_frame_get_buffer(gif_f, 32) >= 0);

                double step = 1.0 / (double)out_fps;
                double next_t = start_sec;
                double dur = (end_sec > start_sec) ? (end_sec - start_sec) : 10.0;
                int64_t pts = 0;
                int cancelled = buf_ok ? 0 : 1;

                while (!cancelled && av_read_frame(in_ctx, pkt) >= 0) {
                    if (native_bridge_is_cancelled(&bridge)) { cancelled = 1; av_packet_unref(pkt); break; }
                    if (pkt->stream_index == v_idx && avcodec_send_packet(dec_ctx, pkt) >= 0) {
                        while (avcodec_receive_frame(dec_ctx, dec_f) >= 0) {
                            double sec = dec_f->pts != AV_NOPTS_VALUE ? dec_f->pts * av_q2d(in_v->time_base) : next_t;
                            if (end_sec > start_sec && sec > end_sec) { av_frame_unref(dec_f); continue; }
                            if (sec >= next_t) {
                                av_frame_make_writable(gif_f);
                                sws_scale(sws, (const uint8_t *const *)dec_f->data, dec_f->linesize,
                                          0, dec_f->height, gif_f->data, gif_f->linesize);
                                gif_f->pts = pts++;
                                next_t = sec + step;
                                if (avcodec_send_frame(enc_ctx, gif_f) >= 0) {
                                    while (avcodec_receive_packet(enc_ctx, out_pkt) >= 0) {
                                        out_pkt->stream_index = out_st->index;
                                        av_packet_rescale_ts(out_pkt, enc_ctx->time_base, out_st->time_base);
                                        av_interleaved_write_frame(out_ctx, out_pkt);
                                        av_packet_unref(out_pkt);
                                    }
                                }
                                native_bridge_report_progress(&bridge, (int)(((sec - start_sec) * 100.0) / dur));
                            }
                            av_frame_unref(dec_f);
                        }
                    }
                    av_packet_unref(pkt);
                }

                if (!cancelled) {
                    avcodec_send_frame(enc_ctx, NULL);
                    while (avcodec_receive_packet(enc_ctx, out_pkt) >= 0) {
                        out_pkt->stream_index = out_st->index;
                        av_packet_rescale_ts(out_pkt, enc_ctx->time_base, out_st->time_base);
                        av_interleaved_write_frame(out_ctx, out_pkt);
                        av_packet_unref(out_pkt);
                    }
                    av_write_trailer(out_ctx);
                    native_bridge_report_progress(&bridge, 100);
                    ok = JNI_TRUE;
                }
                if (sws) sws_freeContext(sws);
                av_frame_free(&gif_f);
                av_frame_free(&dec_f);
                av_packet_free(&out_pkt);
                av_packet_free(&pkt);
            }
            if (out_ctx->pb) avio_closep(&out_ctx->pb);
            avformat_free_context(out_ctx);
        }
        if (enc_ctx) avcodec_free_context(&enc_ctx);
    }

    if (dec_ctx) avcodec_free_context(&dec_ctx);
    avformat_close_input(&in_ctx);
    (*env)->ReleaseStringUTFChars(env, media_path, in_path);
    (*env)->ReleaseStringUTFChars(env, output_path, out_path);
    return ok;
}

/* â”€â”€ 5. Join Audio (decode/resample all inputs -> AAC .m4a) â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€ */
JNIEXPORT jboolean JNICALL
Java_za_kilowatch_ultimatefilemanager_media_FFmpegMediaHelper_nativeJoinAudio(
    JNIEnv *env, jobject thiz,
    jobjectArray input_paths, jstring output_path, jobject callback
) {
    jsize count = (*env)->GetArrayLength(env, input_paths);
    if (count < 2) return JNI_FALSE;
    const char *out_path = (*env)->GetStringUTFChars(env, output_path, NULL);
    if (!out_path) return JNI_FALSE;

    NativeProgressBridge bridge;
    native_bridge_init(&bridge, env, callback);

    const AVCodec *enc = avcodec_find_encoder(AV_CODEC_ID_AAC);
    AVCodecContext *enc_ctx = enc ? avcodec_alloc_context3(enc) : NULL;
    AVFormatContext *out_ctx = NULL;
    jboolean ok = JNI_FALSE;

    if (enc_ctx && avformat_alloc_output_context2(&out_ctx, NULL, "ipod", out_path) >= 0) {
        enc_ctx->sample_rate = 44100;
        av_channel_layout_default(&enc_ctx->ch_layout, 2);
        enc_ctx->sample_fmt = AV_SAMPLE_FMT_FLTP;
        enc_ctx->bit_rate = 192000;
        if (out_ctx->oformat->flags & AVFMT_GLOBALHEADER) enc_ctx->flags |= AV_CODEC_FLAG_GLOBAL_HEADER;
        AVStream *out_st = avformat_new_stream(out_ctx, NULL);

        if (out_st && avcodec_open2(enc_ctx, enc, NULL) >= 0 &&
            avcodec_parameters_from_context(out_st->codecpar, enc_ctx) >= 0 &&
            avio_open(&out_ctx->pb, out_path, AVIO_FLAG_WRITE) >= 0 &&
            avformat_write_header(out_ctx, NULL) >= 0) {

            int frame_size = enc_ctx->frame_size > 0 ? enc_ctx->frame_size : 1024;
            AVAudioFifo *fifo = av_audio_fifo_alloc(enc_ctx->sample_fmt, 2, frame_size * 4);
            AVPacket *out_pkt = av_packet_alloc();
            AVFrame *out_f = av_frame_alloc();
            int64_t next_pts = 0;
            int cancelled = 0;

            for (jsize i = 0; i < count && !cancelled; i++) {
                jstring jpath = (jstring)(*env)->GetObjectArrayElement(env, input_paths, i);
                const char *in_path = (*env)->GetStringUTFChars(env, jpath, NULL);
                AVFormatContext *in_ctx = NULL;
                if (avformat_open_input(&in_ctx, in_path, NULL, NULL) == 0 &&
                    avformat_find_stream_info(in_ctx, NULL) >= 0) {
                    int a_idx = av_find_best_stream(in_ctx, AVMEDIA_TYPE_AUDIO, -1, -1, NULL, 0);
                    if (a_idx >= 0) {
                        const AVCodec *dec = avcodec_find_decoder(in_ctx->streams[a_idx]->codecpar->codec_id);
                        AVCodecContext *dec_ctx = dec ? avcodec_alloc_context3(dec) : NULL;
                        if (dec_ctx && avcodec_parameters_to_context(dec_ctx, in_ctx->streams[a_idx]->codecpar) >= 0 &&
                            avcodec_open2(dec_ctx, dec, NULL) >= 0) {
                            SwrContext *swr = NULL;
                            AVChannelLayout in_ch;
                            if (dec_ctx->ch_layout.nb_channels > 0) av_channel_layout_copy(&in_ch, &dec_ctx->ch_layout);
                            else av_channel_layout_default(&in_ch, 2);
                            if (swr_alloc_set_opts2(&swr, &enc_ctx->ch_layout, enc_ctx->sample_fmt, enc_ctx->sample_rate,
                                                    &in_ch, dec_ctx->sample_fmt, dec_ctx->sample_rate, 0, NULL) >= 0 &&
                                swr_init(swr) >= 0) {
                                AVPacket *pkt = av_packet_alloc();
                                AVFrame *in_f = av_frame_alloc();
                                while (av_read_frame(in_ctx, pkt) >= 0) {
                                    if (native_bridge_is_cancelled(&bridge)) { cancelled = 1; av_packet_unref(pkt); break; }
                                    if (pkt->stream_index == a_idx && avcodec_send_packet(dec_ctx, pkt) >= 0) {
                                        while (avcodec_receive_frame(dec_ctx, in_f) >= 0) {
                                            int max_out = swr_get_out_samples(swr, in_f->nb_samples) + 64;
                                            uint8_t **conv = NULL;
                                            if (av_samples_alloc_array_and_samples(&conv, NULL, 2, max_out, enc_ctx->sample_fmt, 0) >= 0) {
                                                int n = swr_convert(swr, conv, max_out, (const uint8_t **)in_f->extended_data, in_f->nb_samples);
                                                if (n > 0) av_audio_fifo_write(fifo, (void **)conv, n);
                                                av_freep(&conv[0]); av_freep(&conv);
                                            }
                                            while (av_audio_fifo_size(fifo) >= frame_size) {
                                                out_f->nb_samples = frame_size;
                                                av_channel_layout_copy(&out_f->ch_layout, &enc_ctx->ch_layout);
                                                out_f->format = enc_ctx->sample_fmt;
                                                out_f->sample_rate = enc_ctx->sample_rate;
                                                if (av_frame_get_buffer(out_f, 0) >= 0) {
                                                    av_audio_fifo_read(fifo, (void **)out_f->data, frame_size);
                                                    out_f->pts = next_pts; next_pts += frame_size;
                                                    encode_audio_frame_to_out(enc_ctx, out_ctx, out_st, out_f, out_pkt);
                                                }
                                                av_frame_unref(out_f);
                                            }
                                            av_frame_unref(in_f);
                                        }
                                    }
                                    av_packet_unref(pkt);
                                }
                                av_frame_free(&in_f);
                                av_packet_free(&pkt);
                            }
                            if (swr) swr_free(&swr);
                            av_channel_layout_uninit(&in_ch);
                        }
                        if (dec_ctx) avcodec_free_context(&dec_ctx);
                    }
                    avformat_close_input(&in_ctx);
                }
                (*env)->ReleaseStringUTFChars(env, jpath, in_path);
                (*env)->DeleteLocalRef(env, jpath);
                native_bridge_report_progress(&bridge, ((i + 1) * 100) / count);
            }

            if (!cancelled) {
                encode_audio_frame_to_out(enc_ctx, out_ctx, out_st, NULL, out_pkt);
                av_write_trailer(out_ctx);
                ok = JNI_TRUE;
            }
            av_frame_free(&out_f);
            av_packet_free(&out_pkt);
            av_audio_fifo_free(fifo);
        }
        if (out_ctx->pb) avio_closep(&out_ctx->pb);
        avformat_free_context(out_ctx);
    }
    if (enc_ctx) avcodec_free_context(&enc_ctx);
    (*env)->ReleaseStringUTFChars(env, output_path, out_path);
    return ok;
}

/* â”€â”€ 6. Filter Audio via libavfilter (Remove Silence, Speed & Pitch) â”€â”€â”€â”€â”€â”€ */
JNIEXPORT jboolean JNICALL
Java_za_kilowatch_ultimatefilemanager_media_FFmpegMediaHelper_nativeFilterAudio(
    JNIEnv *env, jobject thiz,
    jstring media_path, jstring output_path,
    jstring afilter_str, jobject callback
) {
    const char *in_path = (*env)->GetStringUTFChars(env, media_path, NULL);
    const char *out_path = (*env)->GetStringUTFChars(env, output_path, NULL);
    const char *afilter = (*env)->GetStringUTFChars(env, afilter_str, NULL);
    if (!in_path || !out_path || !afilter) {
        if (in_path) (*env)->ReleaseStringUTFChars(env, media_path, in_path);
        if (out_path) (*env)->ReleaseStringUTFChars(env, output_path, out_path);
        if (afilter) (*env)->ReleaseStringUTFChars(env, afilter_str, afilter);
        return JNI_FALSE;
    }

    NativeProgressBridge bridge;
    native_bridge_init(&bridge, env, callback);

    AVFormatContext *in_ctx = NULL, *out_ctx = NULL;
    if (avformat_open_input(&in_ctx, in_path, NULL, NULL) < 0 ||
        avformat_find_stream_info(in_ctx, NULL) < 0) {
        if (in_ctx) avformat_close_input(&in_ctx);
        (*env)->ReleaseStringUTFChars(env, media_path, in_path);
        (*env)->ReleaseStringUTFChars(env, output_path, out_path);
        (*env)->ReleaseStringUTFChars(env, afilter_str, afilter);
        return JNI_FALSE;
    }

    int a_idx = av_find_best_stream(in_ctx, AVMEDIA_TYPE_AUDIO, -1, -1, NULL, 0);
    if (a_idx < 0) {
        avformat_close_input(&in_ctx);
        (*env)->ReleaseStringUTFChars(env, media_path, in_path);
        (*env)->ReleaseStringUTFChars(env, output_path, out_path);
        (*env)->ReleaseStringUTFChars(env, afilter_str, afilter);
        return JNI_FALSE;
    }

    AVStream *in_st = in_ctx->streams[a_idx];
    const AVCodec *dec = avcodec_find_decoder(in_st->codecpar->codec_id);
    AVCodecContext *dec_ctx = dec ? avcodec_alloc_context3(dec) : NULL;
    jboolean ok = JNI_FALSE;

    if (dec_ctx && avcodec_parameters_to_context(dec_ctx, in_st->codecpar) >= 0 &&
        avcodec_open2(dec_ctx, dec, NULL) >= 0) {
        AVFilterGraph *graph = avfilter_graph_alloc();
        AVFilterContext *src_ctx = NULL, *sink_ctx = NULL;
        char ch_desc[64] = "stereo";
        if (dec_ctx->ch_layout.nb_channels > 0) {
            av_channel_layout_describe(&dec_ctx->ch_layout, ch_desc, sizeof(ch_desc));
        }
            const char *fmt_name = av_get_sample_fmt_name(dec_ctx->sample_fmt);
        if (!fmt_name) fmt_name = "s16";
        char args[256];
        snprintf(args, sizeof(args),
                 "time_base=%d/%d:sample_rate=%d:sample_fmt=%s:channel_layout=%s",
                 1, dec_ctx->sample_rate > 0 ? dec_ctx->sample_rate : 44100,
                 dec_ctx->sample_rate > 0 ? dec_ctx->sample_rate : 44100,
                 fmt_name, ch_desc);

        AVFilterInOut *outputs = avfilter_inout_alloc();
        AVFilterInOut *inputs = avfilter_inout_alloc();

        if (graph && outputs && inputs &&
            avfilter_graph_create_filter(&src_ctx, avfilter_get_by_name("abuffer"), "in", args, NULL, graph) >= 0 &&
            avfilter_graph_create_filter(&sink_ctx, avfilter_get_by_name("abuffersink"), "out", NULL, NULL, graph) >= 0) {
            outputs->name = av_strdup("in"); outputs->filter_ctx = src_ctx; outputs->pad_idx = 0; outputs->next = NULL;
            inputs->name = av_strdup("out"); inputs->filter_ctx = sink_ctx; inputs->pad_idx = 0; inputs->next = NULL;

            if (avfilter_graph_parse_ptr(graph, afilter, &inputs, &outputs, NULL) >= 0 &&
                avfilter_graph_config(graph, NULL) >= 0) {
                const AVCodec *enc = avcodec_find_encoder(AV_CODEC_ID_AAC);
                AVCodecContext *enc_ctx = enc ? avcodec_alloc_context3(enc) : NULL;
                if (enc_ctx && avformat_alloc_output_context2(&out_ctx, NULL, "ipod", out_path) >= 0) {
                    enc_ctx->sample_rate = 44100;
                    av_channel_layout_default(&enc_ctx->ch_layout, 2);
                    enc_ctx->sample_fmt = AV_SAMPLE_FMT_FLTP;
                    enc_ctx->bit_rate = 192000;
                    if (out_ctx->oformat->flags & AVFMT_GLOBALHEADER) enc_ctx->flags |= AV_CODEC_FLAG_GLOBAL_HEADER;
                    AVStream *out_st = avformat_new_stream(out_ctx, NULL);

                    if (out_st && avcodec_open2(enc_ctx, enc, NULL) >= 0 &&
                        avcodec_parameters_from_context(out_st->codecpar, enc_ctx) >= 0 &&
                        avio_open(&out_ctx->pb, out_path, AVIO_FLAG_WRITE) >= 0 &&
                        avformat_write_header(out_ctx, NULL) >= 0) {

                        int frame_size = enc_ctx->frame_size > 0 ? enc_ctx->frame_size : 1024;
                        AVAudioFifo *fifo = av_audio_fifo_alloc(enc_ctx->sample_fmt, 2, frame_size * 4);
                        SwrContext *swr = NULL;
                        AVPacket *pkt = av_packet_alloc();
                        AVPacket *out_pkt = av_packet_alloc();
                        AVFrame *dec_f = av_frame_alloc();
                        AVFrame *filt_f = av_frame_alloc();
                        AVFrame *out_f = av_frame_alloc();
                        int64_t total_us = in_ctx->duration > 0 ? in_ctx->duration : 1;
                        int64_t next_pts = 0;
                        int cancelled = 0;

                        while (av_read_frame(in_ctx, pkt) >= 0) {
                            if (native_bridge_is_cancelled(&bridge)) { cancelled = 1; av_packet_unref(pkt); break; }
                            if (pkt->stream_index == a_idx) {
                                if (pkt->pts != AV_NOPTS_VALUE) {
                                    int64_t cur_us = av_rescale_q(pkt->pts, in_st->time_base, AV_TIME_BASE_Q);
                                    native_bridge_report_progress(&bridge, (int)((cur_us * 100) / total_us));
                                }
                                if (avcodec_send_packet(dec_ctx, pkt) >= 0) {
                                    while (avcodec_receive_frame(dec_ctx, dec_f) >= 0) {
                                        if (av_buffersrc_add_frame_flags(src_ctx, dec_f, AV_BUFFERSRC_FLAG_KEEP_REF) >= 0) {
                                            while (av_buffersink_get_frame(sink_ctx, filt_f) >= 0) {
                                                if (!swr) {
                                                    if (swr_alloc_set_opts2(&swr, &enc_ctx->ch_layout, enc_ctx->sample_fmt, enc_ctx->sample_rate,
                                                                            &filt_f->ch_layout, filt_f->format, filt_f->sample_rate, 0, NULL) < 0 ||
                                                        !swr || swr_init(swr) < 0) {
                                                        if (swr) swr_free(&swr);
                                                        av_frame_unref(filt_f);
                                                        break;
                                                    }
                                                }
                                                int est = swr_get_out_samples(swr, filt_f->nb_samples);
                                                int max_out = est >= 0 ? est + 64 : 0;
                                                uint8_t **conv = NULL;
                                                if (max_out > 0 && av_samples_alloc_array_and_samples(&conv, NULL, 2, max_out, enc_ctx->sample_fmt, 0) >= 0) {
                                                    int n = swr_convert(swr, conv, max_out, (const uint8_t **)filt_f->extended_data, filt_f->nb_samples);
                                                    if (n > 0) av_audio_fifo_write(fifo, (void **)conv, n);
                                                    av_freep(&conv[0]); av_freep(&conv);
                                                }
                                                while (av_audio_fifo_size(fifo) >= frame_size) {
                                                    out_f->nb_samples = frame_size;
                                                    av_channel_layout_copy(&out_f->ch_layout, &enc_ctx->ch_layout);
                                                    out_f->format = enc_ctx->sample_fmt;
                                                    out_f->sample_rate = enc_ctx->sample_rate;
                                                    if (av_frame_get_buffer(out_f, 0) >= 0) {
                                                        av_audio_fifo_read(fifo, (void **)out_f->data, frame_size);
                                                        out_f->pts = next_pts; next_pts += frame_size;
                                                        encode_audio_frame_to_out(enc_ctx, out_ctx, out_st, out_f, out_pkt);
                                                    }
                                                    av_frame_unref(out_f);
                                                }
                                                av_frame_unref(filt_f);
                                            }
                                        }
                                        av_frame_unref(dec_f);
                                    }
                                }
                            }
                            av_packet_unref(pkt);
                        }
                        if (!cancelled) {
                            encode_audio_frame_to_out(enc_ctx, out_ctx, out_st, NULL, out_pkt);
                            av_write_trailer(out_ctx);
                            native_bridge_report_progress(&bridge, 100);
                            ok = JNI_TRUE;
                        }
                        if (swr) swr_free(&swr);
                        av_frame_free(&out_f);
                        av_frame_free(&filt_f);
                        av_frame_free(&dec_f);
                        av_packet_free(&out_pkt);
                        av_packet_free(&pkt);
                        av_audio_fifo_free(fifo);
                    }
                    if (out_ctx->pb) avio_closep(&out_ctx->pb);
                    avformat_free_context(out_ctx);
                } else if (enc_ctx) {
                    avcodec_free_context(&enc_ctx);
                }
                if (enc_ctx) avcodec_free_context(&enc_ctx);
            }
        }
        avfilter_inout_free(&inputs);
        avfilter_inout_free(&outputs);
        avfilter_graph_free(&graph);
    }

    if (dec_ctx) avcodec_free_context(&dec_ctx);
    avformat_close_input(&in_ctx);
    (*env)->ReleaseStringUTFChars(env, media_path, in_path);
    (*env)->ReleaseStringUTFChars(env, output_path, out_path);
    (*env)->ReleaseStringUTFChars(env, afilter_str, afilter);
    return ok;
}

/* â”€â”€ 7. Offline Neural Voice Cleaner via bundled RNNoise (48 kHz) â”€â”€â”€â”€â”€â”€â”€â”€â”€ */
JNIEXPORT jboolean JNICALL
Java_za_kilowatch_ultimatefilemanager_media_FFmpegMediaHelper_nativeDenoiseAudio(
    JNIEnv *env, jobject thiz,
    jstring media_path, jstring output_path,
    jfloat strength, jobject callback
) {
    const char *in_path = (*env)->GetStringUTFChars(env, media_path, NULL);
    const char *out_path = (*env)->GetStringUTFChars(env, output_path, NULL);
    if (!in_path || !out_path) {
        if (in_path) (*env)->ReleaseStringUTFChars(env, media_path, in_path);
        if (out_path) (*env)->ReleaseStringUTFChars(env, output_path, out_path);
        return JNI_FALSE;
    }

    NativeProgressBridge bridge;
    native_bridge_init(&bridge, env, callback);

    float wet = strength;
    if (wet < 0.0f) wet = 0.0f;
    if (wet > 1.0f) wet = 1.0f;
    float dry = 1.0f - wet;

    AVFormatContext *in_ctx = NULL, *out_ctx = NULL;
    if (avformat_open_input(&in_ctx, in_path, NULL, NULL) < 0 ||
        avformat_find_stream_info(in_ctx, NULL) < 0) {
        if (in_ctx) avformat_close_input(&in_ctx);
        (*env)->ReleaseStringUTFChars(env, media_path, in_path);
        (*env)->ReleaseStringUTFChars(env, output_path, out_path);
        return JNI_FALSE;
    }

    int a_idx = av_find_best_stream(in_ctx, AVMEDIA_TYPE_AUDIO, -1, -1, NULL, 0);
    if (a_idx < 0) {
        avformat_close_input(&in_ctx);
        (*env)->ReleaseStringUTFChars(env, media_path, in_path);
        (*env)->ReleaseStringUTFChars(env, output_path, out_path);
        return JNI_FALSE;
    }

    AVStream *in_st = in_ctx->streams[a_idx];
    const AVCodec *dec = avcodec_find_decoder(in_st->codecpar->codec_id);
    AVCodecContext *dec_ctx = dec ? avcodec_alloc_context3(dec) : NULL;
    const AVCodec *enc = avcodec_find_encoder(AV_CODEC_ID_AAC);
    AVCodecContext *enc_ctx = enc ? avcodec_alloc_context3(enc) : NULL;
    jboolean ok = JNI_FALSE;

    if (dec_ctx && enc_ctx &&
        avcodec_parameters_to_context(dec_ctx, in_st->codecpar) >= 0 &&
        avcodec_open2(dec_ctx, dec, NULL) >= 0 &&
        avformat_alloc_output_context2(&out_ctx, NULL, "ipod", out_path) >= 0) {

        enc_ctx->sample_rate = 48000;
        av_channel_layout_default(&enc_ctx->ch_layout, 1);
        enc_ctx->sample_fmt = AV_SAMPLE_FMT_FLTP;
        enc_ctx->bit_rate = 160000;
        if (out_ctx->oformat->flags & AVFMT_GLOBALHEADER) enc_ctx->flags |= AV_CODEC_FLAG_GLOBAL_HEADER;
        AVStream *out_st = avformat_new_stream(out_ctx, NULL);

        if (out_st && avcodec_open2(enc_ctx, enc, NULL) >= 0 &&
            avcodec_parameters_from_context(out_st->codecpar, enc_ctx) >= 0 &&
            avio_open(&out_ctx->pb, out_path, AVIO_FLAG_WRITE) >= 0 &&
            avformat_write_header(out_ctx, NULL) >= 0) {

            SwrContext *swr = NULL;
            AVChannelLayout in_ch;
            if (dec_ctx->ch_layout.nb_channels > 0) av_channel_layout_copy(&in_ch, &dec_ctx->ch_layout);
            else av_channel_layout_default(&in_ch, 1);
            AVChannelLayout mono = AV_CHANNEL_LAYOUT_MONO;

            if (swr_alloc_set_opts2(&swr, &mono, AV_SAMPLE_FMT_FLT, 48000,
                                    &in_ch, dec_ctx->sample_fmt, dec_ctx->sample_rate, 0, NULL) >= 0 &&
                swr_init(swr) >= 0) {

                DenoiseState *st = rnnoise_create(NULL);
                const int rnn_n = 480; // RNNoise fixed 10ms frame at 48 kHz
                int enc_n = enc_ctx->frame_size > 0 ? enc_ctx->frame_size : 1024;
                AVAudioFifo *in_fifo = av_audio_fifo_alloc(AV_SAMPLE_FMT_FLT, 1, rnn_n * 8);
                AVAudioFifo *out_fifo = av_audio_fifo_alloc(AV_SAMPLE_FMT_FLTP, 1, enc_n * 8);

                AVPacket *pkt = av_packet_alloc();
                AVPacket *out_pkt = av_packet_alloc();
                AVFrame *dec_f = av_frame_alloc();
                AVFrame *out_f = av_frame_alloc();
                float rnn_in[480], rnn_out[480], blended[480];
                int64_t total_us = in_ctx->duration > 0 ? in_ctx->duration : 0;
                int64_t next_pts = 0;
                int cancelled = (!st || !in_fifo || !out_fifo || !pkt || !out_pkt || !dec_f || !out_f) ? 1 : 0;

                while (!cancelled && av_read_frame(in_ctx, pkt) >= 0) {
                    if (native_bridge_is_cancelled(&bridge)) { cancelled = 1; av_packet_unref(pkt); break; }
                    if (pkt->stream_index == a_idx) {
                        if (total_us > 0 && pkt->pts != AV_NOPTS_VALUE) {
                            int64_t cur_us = av_rescale_q(pkt->pts, in_st->time_base, AV_TIME_BASE_Q);
                            native_bridge_report_progress(&bridge, (int)((cur_us * 100) / total_us));
                        }
                        if (avcodec_send_packet(dec_ctx, pkt) >= 0) {
                            while (avcodec_receive_frame(dec_ctx, dec_f) >= 0) {
                                int est = swr_get_out_samples(swr, dec_f->nb_samples);
                                int max_out = est >= 0 ? est + 64 : 0;
                                float *pcm = max_out > 0 ? (float *)malloc((size_t)max_out * sizeof(float)) : NULL;
                                if (pcm) {
                                    uint8_t *planes[1] = { (uint8_t *)pcm };
                                    int n = swr_convert(swr, planes, max_out, (const uint8_t **)dec_f->extended_data, dec_f->nb_samples);
                                    if (n > 0) {
                                        void *ptrs[1] = { pcm };
                                        av_audio_fifo_write(in_fifo, ptrs, n);
                                    }
                                    free(pcm);
                                }
                                while (av_audio_fifo_size(in_fifo) >= rnn_n) {
                                    void *r_ptrs[1] = { rnn_in };
                                    av_audio_fifo_read(in_fifo, r_ptrs, rnn_n);
                                    // RNNoise expects 16-bit PCM range (-32768..32767) in float
                                    for (int k = 0; k < rnn_n; k++) rnn_in[k] *= 32768.0f;
                                    rnnoise_process_frame(st, rnn_out, rnn_in);
                                    for (int k = 0; k < rnn_n; k++) {
                                        blended[k] = ((rnn_out[k] * wet) + (rnn_in[k] * dry)) / 32768.0f;
                                    }
                                    void *w_ptrs[1] = { blended };
                                    av_audio_fifo_write(out_fifo, w_ptrs, rnn_n);

                                    while (av_audio_fifo_size(out_fifo) >= enc_n) {
                                        out_f->nb_samples = enc_n;
                                        av_channel_layout_copy(&out_f->ch_layout, &enc_ctx->ch_layout);
                                        out_f->format = enc_ctx->sample_fmt;
                                        out_f->sample_rate = enc_ctx->sample_rate;
                                        if (av_frame_get_buffer(out_f, 0) >= 0) {
                                            av_audio_fifo_read(out_fifo, (void **)out_f->data, enc_n);
                                            out_f->pts = next_pts; next_pts += enc_n;
                                            encode_audio_frame_to_out(enc_ctx, out_ctx, out_st, out_f, out_pkt);
                                        }
                                        av_frame_unref(out_f);
                                    }
                                }
                                av_frame_unref(dec_f);
                            }
                        }
                    }
                    av_packet_unref(pkt);
                }

                if (!cancelled) {
                    encode_audio_frame_to_out(enc_ctx, out_ctx, out_st, NULL, out_pkt);
                    av_write_trailer(out_ctx);
                    native_bridge_report_progress(&bridge, 100);
                    ok = JNI_TRUE;
                }
                if (st) rnnoise_destroy(st);
                av_frame_free(&out_f);
                av_frame_free(&dec_f);
                av_packet_free(&out_pkt);
                av_packet_free(&pkt);
                av_audio_fifo_free(in_fifo);
                av_audio_fifo_free(out_fifo);
            }
            if (swr) swr_free(&swr);
            av_channel_layout_uninit(&in_ch);
            av_channel_layout_uninit(&mono);
        }
        if (out_ctx->pb) avio_closep(&out_ctx->pb);
        avformat_free_context(out_ctx);
    }

    if (enc_ctx) avcodec_free_context(&enc_ctx);
    if (dec_ctx) avcodec_free_context(&dec_ctx);
    avformat_close_input(&in_ctx);
    (*env)->ReleaseStringUTFChars(env, media_path, in_path);
    (*env)->ReleaseStringUTFChars(env, output_path, out_path);
    return ok;
}




