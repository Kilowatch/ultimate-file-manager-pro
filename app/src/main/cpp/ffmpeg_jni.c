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
#include <libavutil/display.h>
#include <libavutil/log.h>
#include <math.h>
#include <stdlib.h>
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

/* Shared helpers for media tools */
static int get_stream_rotation_deg(AVStream *st) {
    if (!st || !st->codecpar) return 0;
    const AVPacketSideData *sd = av_packet_side_data_get(
        st->codecpar->coded_side_data,
        st->codecpar->nb_coded_side_data,
        AV_PKT_DATA_DISPLAYMATRIX);
    if (!sd || !sd->data || sd->size < 9 * (int)sizeof(int32_t)) return 0;
    double theta = av_display_rotation_get((const int32_t *)sd->data);
    if (isnan(theta)) return 0;
    int cw = ((int)lrint(-theta)) % 360;
    if (cw < 0) cw += 360;
    if (cw >= 45 && cw < 135) return 90;
    if (cw >= 135 && cw < 225) return 180;
    if (cw >= 225 && cw < 315) return 270;
    return 0;
}

static const char *get_display_rotation_filter(AVStream *st) {
    int cw = get_stream_rotation_deg(st);
    if (cw == 90) return "transpose=1";
    if (cw == 270) return "transpose=2";
    if (cw == 180) return "hflip,vflip";
    return NULL;
}

static int clamp_aac_sample_rate(int sr) {
    static const int valid_rates[] = {
        8000, 11025, 12000, 16000, 22050, 24000, 32000, 44100, 48000, 64000, 88200, 96000
    };
    const int n = (int)(sizeof(valid_rates) / sizeof(valid_rates[0]));
    if (sr <= 0) return 44100;
    int best = valid_rates[0];
    int best_diff = abs(sr - best);
    for (int i = 1; i < n; i++) {
        int diff = abs(sr - valid_rates[i]);
        if (diff < best_diff) {
            best_diff = diff;
            best = valid_rates[i];
        }
    }
    return best;
}

static int is_mp4_audio_codec(enum AVCodecID id) {
    return id == AV_CODEC_ID_AAC || id == AV_CODEC_ID_MP3;
}

static int is_mp4_video_codec(enum AVCodecID id) {
    return id == AV_CODEC_ID_H264 || id == AV_CODEC_ID_HEVC || id == AV_CODEC_ID_MPEG4;
}

static int write_header_faststart(AVFormatContext *out_ctx) {
    AVDictionary *opts = NULL;
    av_dict_set(&opts, "movflags", "+faststart", 0);
    int ret = avformat_write_header(out_ctx, &opts);
    av_dict_free(&opts);
    return ret;
}

static int is_mp4_like_format(const AVOutputFormat *ofmt) {
    if (!ofmt || !ofmt->name) return 0;
    return strstr(ofmt->name, "mp4") != NULL ||
           strstr(ofmt->name, "ipod") != NULL ||
           strstr(ofmt->name, "mov") != NULL;
}

static int find_real_video_stream(AVFormatContext *ctx) {
    int v_idx = av_find_best_stream(ctx, AVMEDIA_TYPE_VIDEO, -1, -1, NULL, 0);
    if (v_idx >= 0 && !(ctx->streams[v_idx]->disposition & AV_DISPOSITION_ATTACHED_PIC)) {
        return v_idx;
    }
    for (unsigned i = 0; i < ctx->nb_streams; i++) {
        if (ctx->streams[i]->codecpar->codec_type == AVMEDIA_TYPE_VIDEO &&
            !(ctx->streams[i]->disposition & AV_DISPOSITION_ATTACHED_PIC)) {
            return (int)i;
        }
    }
    return -1;
}

static int encode_audio_frame_to_out(
    AVCodecContext *enc_ctx, AVFormatContext *out_ctx, AVStream *out_st,
    AVFrame *frame, AVPacket *out_pkt, int64_t *written_packets
) {
    int ret = avcodec_send_frame(enc_ctx, frame);
    if (ret == AVERROR(EAGAIN)) {
        while (avcodec_receive_packet(enc_ctx, out_pkt) == 0) {
            out_pkt->stream_index = out_st->index;
            av_packet_rescale_ts(out_pkt, enc_ctx->time_base, out_st->time_base);
            if (av_interleaved_write_frame(out_ctx, out_pkt) >= 0 && written_packets) {
                (*written_packets)++;
            }
            av_packet_unref(out_pkt);
        }
        ret = avcodec_send_frame(enc_ctx, frame);
    }
    if (ret < 0 && ret != AVERROR_EOF) return ret;
    while (avcodec_receive_packet(enc_ctx, out_pkt) == 0) {
        out_pkt->stream_index = out_st->index;
        av_packet_rescale_ts(out_pkt, enc_ctx->time_base, out_st->time_base);
        if (av_interleaved_write_frame(out_ctx, out_pkt) >= 0 && written_packets) {
            (*written_packets)++;
        }
        av_packet_unref(out_pkt);
    }
    return 0;
}

static int encode_video_frame_to_out(
    AVCodecContext *enc_ctx, AVFormatContext *out_ctx, AVStream *out_st,
    AVFrame *frame, AVPacket *out_pkt, int64_t *written_packets
) {
    int ret = avcodec_send_frame(enc_ctx, frame);
    if (ret == AVERROR(EAGAIN)) {
        while (avcodec_receive_packet(enc_ctx, out_pkt) == 0) {
            out_pkt->stream_index = out_st->index;
            av_packet_rescale_ts(out_pkt, enc_ctx->time_base, out_st->time_base);
            if (av_interleaved_write_frame(out_ctx, out_pkt) >= 0 && written_packets) {
                (*written_packets)++;
            }
            av_packet_unref(out_pkt);
        }
        ret = avcodec_send_frame(enc_ctx, frame);
    }
    if (ret < 0 && ret != AVERROR_EOF) return ret;
    while (avcodec_receive_packet(enc_ctx, out_pkt) == 0) {
        out_pkt->stream_index = out_st->index;
        av_packet_rescale_ts(out_pkt, enc_ctx->time_base, out_st->time_base);
        if (av_interleaved_write_frame(out_ctx, out_pkt) >= 0 && written_packets) {
            (*written_packets)++;
        }
        av_packet_unref(out_pkt);
    }
    return 0;
}

static void drain_audio_fifo_to_encoder(
    AVAudioFifo *fifo, AVCodecContext *enc_ctx, AVFormatContext *out_ctx,
    AVStream *out_st, AVFrame *out_f, AVPacket *out_pkt,
    int frame_size, int64_t *next_pts, int64_t *written_packets
) {
    int can_small = (enc_ctx->codec &&
        ((enc_ctx->codec->capabilities & AV_CODEC_CAP_SMALL_LAST_FRAME) ||
         (enc_ctx->codec->capabilities & AV_CODEC_CAP_VARIABLE_FRAME_SIZE)));
    while (av_audio_fifo_size(fifo) > 0) {
        int avail = av_audio_fifo_size(fifo);
        int to_read = avail >= frame_size ? frame_size : avail;
        int alloc_n = (to_read < frame_size && !can_small) ? frame_size : to_read;
        out_f->nb_samples = alloc_n;
        av_channel_layout_copy(&out_f->ch_layout, &enc_ctx->ch_layout);
        out_f->format = enc_ctx->sample_fmt;
        out_f->sample_rate = enc_ctx->sample_rate;
        if (av_frame_get_buffer(out_f, 0) >= 0) {
            if (alloc_n > to_read) {
                av_samples_set_silence(out_f->data, to_read, alloc_n - to_read,
                                       enc_ctx->ch_layout.nb_channels, enc_ctx->sample_fmt);
            }
            av_audio_fifo_read(fifo, (void **)out_f->data, to_read);
            out_f->pts = *next_pts;
            *next_pts += alloc_n;
            encode_audio_frame_to_out(enc_ctx, out_ctx, out_st, out_f, out_pkt, written_packets);
        }
        av_frame_unref(out_f);
    }
}

/* Probe first video frame to obtain true pixel format & dimensions, then rewind */
static int probe_first_video_frame(
    AVFormatContext *in_ctx, int v_idx, AVCodecContext *dec_ctx,
    int *out_w, int *out_h, enum AVPixelFormat *out_pix_fmt, AVRational *out_sar
) {
    AVPacket *pkt = av_packet_alloc();
    AVFrame *f = av_frame_alloc();
    int found = 0;
    if (pkt && f) {
        int packets_checked = 0;
        while (!found && av_read_frame(in_ctx, pkt) >= 0 && packets_checked < 500) {
            if (pkt->stream_index == v_idx) {
                packets_checked++;
                if (avcodec_send_packet(dec_ctx, pkt) >= 0) {
                    if (avcodec_receive_frame(dec_ctx, f) == 0) {
                        *out_w = f->width;
                        *out_h = f->height;
                        *out_pix_fmt = (enum AVPixelFormat)f->format;
                        *out_sar = f->sample_aspect_ratio;
                        found = 1;
                    }
                }
            }
            av_packet_unref(pkt);
        }
        if (!found) {
            avcodec_send_packet(dec_ctx, NULL);
            if (avcodec_receive_frame(dec_ctx, f) == 0) {
                *out_w = f->width;
                *out_h = f->height;
                *out_pix_fmt = (enum AVPixelFormat)f->format;
                *out_sar = f->sample_aspect_ratio;
                found = 1;
            }
        }
    }
    av_frame_free(&f);
    av_packet_free(&pkt);
    int64_t start_ts = (in_ctx->start_time != AV_NOPTS_VALUE) ? in_ctx->start_time : 0;
    av_seek_frame(in_ctx, -1, start_ts, AVSEEK_FLAG_BACKWARD);
    avcodec_flush_buffers(dec_ctx);
    return found;
}

/* Probe first audio frame to obtain true sample_fmt, ch_layout, sample_rate, then rewind */
static int probe_first_audio_frame(
    AVFormatContext *in_ctx, int a_idx, AVCodecContext *dec_ctx,
    int *out_sr, enum AVSampleFormat *out_fmt, AVChannelLayout *out_ch
) {
    AVPacket *pkt = av_packet_alloc();
    AVFrame *f = av_frame_alloc();
    int found = 0;
    if (pkt && f) {
        int packets_checked = 0;
        while (!found && av_read_frame(in_ctx, pkt) >= 0 && packets_checked < 500) {
            if (pkt->stream_index == a_idx) {
                packets_checked++;
                if (avcodec_send_packet(dec_ctx, pkt) >= 0) {
                    if (avcodec_receive_frame(dec_ctx, f) == 0) {
                        *out_sr = f->sample_rate > 0 ? f->sample_rate : (dec_ctx->sample_rate > 0 ? dec_ctx->sample_rate : 44100);
                        *out_fmt = (enum AVSampleFormat)f->format;
                        if (f->ch_layout.nb_channels > 0) {
                            av_channel_layout_copy(out_ch, &f->ch_layout);
                        } else if (dec_ctx->ch_layout.nb_channels > 0) {
                            av_channel_layout_copy(out_ch, &dec_ctx->ch_layout);
                        } else {
                            av_channel_layout_default(out_ch, 2);
                        }
                        found = 1;
                    }
                }
            }
            av_packet_unref(pkt);
        }
        if (!found) {
            avcodec_send_packet(dec_ctx, NULL);
            if (avcodec_receive_frame(dec_ctx, f) == 0) {
                *out_sr = f->sample_rate > 0 ? f->sample_rate : 44100;
                *out_fmt = (enum AVSampleFormat)f->format;
                if (f->ch_layout.nb_channels > 0) av_channel_layout_copy(out_ch, &f->ch_layout);
                else av_channel_layout_default(out_ch, 2);
                found = 1;
            }
        }
    }
    av_frame_free(&f);
    av_packet_free(&pkt);
    int64_t start_ts = (in_ctx->start_time != AV_NOPTS_VALUE) ? in_ctx->start_time : 0;
    av_seek_frame(in_ctx, -1, start_ts, AVSEEK_FLAG_BACKWARD);
    avcodec_flush_buffers(dec_ctx);
    return found;
}

/* ── 0. Fast Media Probe [durationMs, width, height, fpsX100, rotationDeg, hasAudio] ── */
JNIEXPORT jlongArray JNICALL
Java_za_kilowatch_ultimatefilemanager_media_FFmpegMediaHelper_nativeProbeMedia(
    JNIEnv *env, jobject thiz, jstring media_path
) {
    const char *in_path = (*env)->GetStringUTFChars(env, media_path, NULL);
    if (!in_path) return NULL;

    AVFormatContext *in_ctx = NULL;
    if (avformat_open_input(&in_ctx, in_path, NULL, NULL) < 0 ||
        avformat_find_stream_info(in_ctx, NULL) < 0) {
        if (in_ctx) avformat_close_input(&in_ctx);
        (*env)->ReleaseStringUTFChars(env, media_path, in_path);
        return NULL;
    }
    (*env)->ReleaseStringUTFChars(env, media_path, in_path);

    int v_idx = find_real_video_stream(in_ctx);
    int a_idx = av_find_best_stream(in_ctx, AVMEDIA_TYPE_AUDIO, -1, -1, NULL, 0);

    jlong duration_ms = 0;
    if (in_ctx->duration > 0 && in_ctx->duration != AV_NOPTS_VALUE) {
        duration_ms = (jlong)(in_ctx->duration / 1000);
    } else if (v_idx >= 0 && in_ctx->streams[v_idx]->duration > 0 &&
               in_ctx->streams[v_idx]->duration != AV_NOPTS_VALUE) {
        duration_ms = (jlong)av_rescale_q(in_ctx->streams[v_idx]->duration,
                                          in_ctx->streams[v_idx]->time_base,
                                          (AVRational){1, 1000});
    } else if (a_idx >= 0 && in_ctx->streams[a_idx]->duration > 0 &&
               in_ctx->streams[a_idx]->duration != AV_NOPTS_VALUE) {
        duration_ms = (jlong)av_rescale_q(in_ctx->streams[a_idx]->duration,
                                          in_ctx->streams[a_idx]->time_base,
                                          (AVRational){1, 1000});
    }

    jlong width = 0, height = 0, fps_x100 = 0, rot_deg = 0;
    if (v_idx >= 0) {
        AVStream *vs = in_ctx->streams[v_idx];
        width = vs->codecpar->width;
        height = vs->codecpar->height;
        AVRational fr = av_guess_frame_rate(in_ctx, vs, NULL);
        if (fr.num > 0 && fr.den > 0) {
            double fps = av_q2d(fr);
            if (!isnan(fps) && fps > 0.0 && fps <= 240.0) {
                fps_x100 = (jlong)lrint(fps * 100.0);
            }
        }
        rot_deg = get_stream_rotation_deg(vs);
    }
    jlong has_audio = (a_idx >= 0) ? 1 : 0;

    avformat_close_input(&in_ctx);

    jlong out_vals[6] = { duration_ms, width, height, fps_x100, rot_deg, has_audio };
    jlongArray arr = (*env)->NewLongArray(env, 6);
    if (arr) {
        (*env)->SetLongArrayRegion(env, arr, 0, 6, out_vals);
    }
    return arr;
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

    int in_sr = dec_ctx->sample_rate > 0 ? dec_ctx->sample_rate : 44100;
    int64_t total_us = in_ctx->duration > 0 ? in_ctx->duration : 0;
    int is_mp3 = (strcasecmp(fmt, "mp3") == 0);
    int br = bitrate_kbps > 0 ? bitrate_kbps : 192;
    jboolean ok = JNI_FALSE;

    if (is_mp3) {
        FILE *fp = fopen(out_path, "wb");
        lame_global_flags *gfp = fp ? lame_init() : NULL;
        if (fp && gfp) {
            int out_sr = in_sr;
            if (out_sr > 48000) out_sr = 48000;
            lame_set_num_channels(gfp, 2);
            lame_set_in_samplerate(gfp, out_sr);
            lame_set_brate(gfp, br);
            lame_set_mode(gfp, JOINT_STEREO);
            lame_set_quality(gfp, 2);
            lame_set_bWriteVbrTag(gfp, 0);

            if (lame_init_params(gfp) >= 0) {
                SwrContext *swr = NULL;
                AVChannelLayout out_ch = AV_CHANNEL_LAYOUT_STEREO;
                AVChannelLayout in_ch = {0};
                if (dec_ctx->ch_layout.nb_channels > 0) {
                    av_channel_layout_copy(&in_ch, &dec_ctx->ch_layout);
                } else {
                    av_channel_layout_default(&in_ch, 2);
                }
                if (swr_alloc_set_opts2(&swr, &out_ch, AV_SAMPLE_FMT_S16, out_sr,
                                        &in_ch, dec_ctx->sample_fmt, in_sr, 0, NULL) >= 0 &&
                    swr_init(swr) >= 0) {
                    AVPacket *pkt = av_packet_alloc();
                    AVFrame *frame = av_frame_alloc();
                    unsigned char mp3buf[32768];
                    int64_t written_bytes = 0;
                    int cancelled = (!pkt || !frame) ? 1 : 0;

                    while (!cancelled && av_read_frame(in_ctx, pkt) >= 0) {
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
                                                    if (written > 0) {
                                                        fwrite(dyn_buf, 1, (size_t)written, fp);
                                                        written_bytes += written;
                                                    }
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
                        avcodec_send_packet(dec_ctx, NULL);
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
                                            if (written > 0) {
                                                fwrite(dyn_buf, 1, (size_t)written, fp);
                                                written_bytes += written;
                                            }
                                            if (dyn_buf != mp3buf) free(dyn_buf);
                                        }
                                    }
                                    free(pcm);
                                }
                            }
                            av_frame_unref(frame);
                        }
                        int swr_rem = swr_get_out_samples(swr, 0);
                        if (swr_rem > 0) {
                            int max_out = swr_rem + 64;
                            int16_t *pcm = (int16_t *)malloc((size_t)max_out * 2 * sizeof(int16_t));
                            if (pcm) {
                                uint8_t *out_planes[1] = { (uint8_t *)pcm };
                                int n = swr_convert(swr, out_planes, max_out, NULL, 0);
                                if (n > 0) {
                                    size_t req_buf = (size_t)n * 5 / 4 + 7200;
                                    unsigned char *dyn_buf = req_buf > sizeof(mp3buf) ? (unsigned char *)malloc(req_buf) : mp3buf;
                                    size_t buf_sz = req_buf > sizeof(mp3buf) ? req_buf : sizeof(mp3buf);
                                    if (dyn_buf) {
                                        int written = lame_encode_buffer_interleaved(gfp, pcm, n, dyn_buf, (int)buf_sz);
                                        if (written > 0) {
                                            fwrite(dyn_buf, 1, (size_t)written, fp);
                                            written_bytes += written;
                                        }
                                        if (dyn_buf != mp3buf) free(dyn_buf);
                                    }
                                }
                                free(pcm);
                            }
                        }
                        int flush = lame_encode_flush(gfp, mp3buf, sizeof(mp3buf));
                        if (flush > 0) {
                            fwrite(mp3buf, 1, (size_t)flush, fp);
                            written_bytes += flush;
                        }
                        native_bridge_report_progress(&bridge, 100);
                        ok = (written_bytes > 0) ? JNI_TRUE : JNI_FALSE;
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
        enum AVCodecID codec_id = AV_CODEC_ID_AAC;
        const char *mux_name = "ipod";
        enum AVSampleFormat enc_fmt = AV_SAMPLE_FMT_FLTP;
        int out_sr = clamp_aac_sample_rate(in_sr);

        if (strcasecmp(fmt, "wav") == 0) {
            codec_id = AV_CODEC_ID_PCM_S16LE; mux_name = "wav"; enc_fmt = AV_SAMPLE_FMT_S16; out_sr = in_sr;
        } else if (strcasecmp(fmt, "flac") == 0) {
            codec_id = AV_CODEC_ID_FLAC; mux_name = "flac"; enc_fmt = AV_SAMPLE_FMT_S16; out_sr = in_sr;
        } else if (strcasecmp(fmt, "ogg") == 0) {
            codec_id = AV_CODEC_ID_VORBIS; mux_name = "ogg"; enc_fmt = AV_SAMPLE_FMT_FLTP; out_sr = in_sr;
        } else if (strcasecmp(fmt, "opus") == 0) {
            codec_id = AV_CODEC_ID_OPUS; mux_name = "ogg"; enc_fmt = AV_SAMPLE_FMT_FLTP; out_sr = 48000;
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
            int header_ok = 0;
            if (out_st && avcodec_open2(enc_ctx, enc, NULL) >= 0 &&
                avcodec_parameters_from_context(out_st->codecpar, enc_ctx) >= 0 &&
                avio_open(&out_ctx->pb, out_path, AVIO_FLAG_WRITE) >= 0) {
                int hdr_ret = is_mp4_like_format(out_ctx->oformat)
                    ? write_header_faststart(out_ctx)
                    : avformat_write_header(out_ctx, NULL);
                header_ok = (hdr_ret >= 0);
            }
            if (header_ok) {
                SwrContext *swr = NULL;
                AVChannelLayout in_ch = {0};
                if (dec_ctx->ch_layout.nb_channels > 0) av_channel_layout_copy(&in_ch, &dec_ctx->ch_layout);
                else av_channel_layout_default(&in_ch, 2);

                if (swr_alloc_set_opts2(&swr, &enc_ctx->ch_layout, enc_ctx->sample_fmt, enc_ctx->sample_rate,
                                        &in_ch, dec_ctx->sample_fmt, in_sr, 0, NULL) >= 0 &&
                    swr_init(swr) >= 0) {
                    int frame_size = enc_ctx->frame_size > 0 ? enc_ctx->frame_size : 1024;
                    AVAudioFifo *fifo = av_audio_fifo_alloc(enc_ctx->sample_fmt, 2, frame_size * 4);
                    AVPacket *pkt = av_packet_alloc();
                    AVPacket *out_pkt = av_packet_alloc();
                    AVFrame *in_f = av_frame_alloc();
                    AVFrame *out_f = av_frame_alloc();
                    int64_t next_pts = 0;
                    int64_t written_packets = 0;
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
                                    int est = swr_get_out_samples(swr, in_f->nb_samples);
                                    int max_out = est >= 0 ? est + 64 : 0;
                                    uint8_t **conv = NULL;
                                    if (max_out > 0 && av_samples_alloc_array_and_samples(&conv, NULL, 2, max_out, enc_ctx->sample_fmt, 0) >= 0) {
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
                                            encode_audio_frame_to_out(enc_ctx, out_ctx, out_st, out_f, out_pkt, &written_packets);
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
                        avcodec_send_packet(dec_ctx, NULL);
                        while (avcodec_receive_frame(dec_ctx, in_f) >= 0) {
                            int est = swr_get_out_samples(swr, in_f->nb_samples);
                            int max_out = est >= 0 ? est + 64 : 0;
                            uint8_t **conv = NULL;
                            if (max_out > 0 && av_samples_alloc_array_and_samples(&conv, NULL, 2, max_out, enc_ctx->sample_fmt, 0) >= 0) {
                                int n = swr_convert(swr, conv, max_out, (const uint8_t **)in_f->extended_data, in_f->nb_samples);
                                if (n > 0) av_audio_fifo_write(fifo, (void **)conv, n);
                                av_freep(&conv[0]);
                                av_freep(&conv);
                            }
                            av_frame_unref(in_f);
                        }
                        int swr_rem = swr_get_out_samples(swr, 0);
                        if (swr_rem > 0) {
                            int max_out = swr_rem + 64;
                            uint8_t **conv = NULL;
                            if (av_samples_alloc_array_and_samples(&conv, NULL, 2, max_out, enc_ctx->sample_fmt, 0) >= 0) {
                                int n = swr_convert(swr, conv, max_out, NULL, 0);
                                if (n > 0) av_audio_fifo_write(fifo, (void **)conv, n);
                                av_freep(&conv[0]);
                                av_freep(&conv);
                            }
                        }
                        drain_audio_fifo_to_encoder(fifo, enc_ctx, out_ctx, out_st, out_f, out_pkt,
                                                    frame_size, &next_pts, &written_packets);
                        encode_audio_frame_to_out(enc_ctx, out_ctx, out_st, NULL, out_pkt, &written_packets);
                        av_write_trailer(out_ctx);
                        native_bridge_report_progress(&bridge, 100);
                        ok = (written_packets > 0) ? JNI_TRUE : JNI_FALSE;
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

/* ── 1. Trim Video / Cut Audio (lossless remux range) ───────────────────── */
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
    int64_t *last_dts = (int64_t *)malloc(in_ctx->nb_streams * sizeof(int64_t));
    int64_t *acc_us = (int64_t *)calloc(in_ctx->nb_streams, sizeof(int64_t));
    if (!stream_map || !last_dts || !acc_us) {
        free(stream_map);
        free(last_dts);
        free(acc_us);
        avformat_free_context(out_ctx);
        avformat_close_input(&in_ctx);
        (*env)->ReleaseStringUTFChars(env, media_path, in_path);
        (*env)->ReleaseStringUTFChars(env, output_path, out_path);
        return JNI_FALSE;
    }

    int has_video = 0;
    int mapped_count = 0;
    for (unsigned i = 0; i < in_ctx->nb_streams; i++) {
        stream_map[i] = -1;
        last_dts[i] = AV_NOPTS_VALUE;
        AVStream *in_st = in_ctx->streams[i];
        if (in_st->disposition & AV_DISPOSITION_ATTACHED_PIC) continue;
        enum AVMediaType mt = in_st->codecpar->codec_type;
        if (mt == AVMEDIA_TYPE_VIDEO || (mt == AVMEDIA_TYPE_AUDIO && !drop_audio)) {
            AVStream *out_st = avformat_new_stream(out_ctx, NULL);
            if (out_st) {
                avcodec_parameters_copy(out_st->codecpar, in_st->codecpar);
                out_st->codecpar->codec_tag = 0;
                stream_map[i] = out_st->index;
                if (mt == AVMEDIA_TYPE_VIDEO) has_video = 1;
                mapped_count++;
            }
        }
    }

    jboolean ok = JNI_FALSE;
    if (mapped_count > 0 && avio_open(&out_ctx->pb, out_path, AVIO_FLAG_WRITE) >= 0) {
        int hdr_ret = is_mp4_like_format(out_ctx->oformat)
            ? write_header_faststart(out_ctx)
            : avformat_write_header(out_ctx, NULL);
        if (hdr_ret >= 0) {
            int64_t container_start_us = (in_ctx->start_time != AV_NOPTS_VALUE) ? in_ctx->start_time : 0;
            if (start_sec > 0.0) {
                int64_t seek_target = container_start_us + (int64_t)(start_sec * AV_TIME_BASE);
                av_seek_frame(in_ctx, -1, seek_target, AVSEEK_FLAG_BACKWARD);
            }
            double total_dur = (end_sec > start_sec) ? (end_sec - start_sec)
                : (in_ctx->duration > 0 ? (double)in_ctx->duration / AV_TIME_BASE : 1.0);
            if (total_dur <= 0.0) total_dur = 1.0;

            AVPacket *pkt = av_packet_alloc();
            int64_t common_base_us = AV_NOPTS_VALUE;
            int got_video_key = 0;
            int64_t written_packets = 0;
            int cancelled = (pkt == NULL) ? 1 : 0;

            while (!cancelled && av_read_frame(in_ctx, pkt) >= 0) {
                if (native_bridge_is_cancelled(&bridge)) { cancelled = 1; av_packet_unref(pkt); break; }
                int out_idx = stream_map[pkt->stream_index];
                if (out_idx >= 0) {
                    AVStream *in_st = in_ctx->streams[pkt->stream_index];
                    AVStream *out_st = out_ctx->streams[out_idx];
                    int64_t raw_ts = (pkt->pts != AV_NOPTS_VALUE) ? pkt->pts : pkt->dts;
                    int64_t pkt_us;
                    if (raw_ts != AV_NOPTS_VALUE) {
                        pkt_us = av_rescale_q(raw_ts, in_st->time_base, AV_TIME_BASE_Q);
                    } else {
                        pkt_us = container_start_us + acc_us[pkt->stream_index];
                    }
                    int64_t pkt_dur_us = (pkt->duration > 0)
                        ? av_rescale_q(pkt->duration, in_st->time_base, AV_TIME_BASE_Q)
                        : 20000;
                    acc_us[pkt->stream_index] = (pkt_us - container_start_us) + pkt_dur_us;

                    double sec = (double)(pkt_us - container_start_us) / (double)AV_TIME_BASE;
                    if (end_sec > start_sec && sec > end_sec + 1.0) {
                        av_packet_unref(pkt);
                        break;
                    }
                    if (end_sec > start_sec && sec > end_sec) {
                        av_packet_unref(pkt);
                        continue;
                    }

                    if (has_video) {
                        if (in_st->codecpar->codec_type == AVMEDIA_TYPE_VIDEO) {
                            if (!got_video_key) {
                                if (start_sec > 0.0 && sec < start_sec - 0.5) {
                                    av_packet_unref(pkt);
                                    continue;
                                }
                                if (!(pkt->flags & AV_PKT_FLAG_KEY)) {
                                    av_packet_unref(pkt);
                                    continue;
                                }
                                got_video_key = 1;
                                common_base_us = pkt_us;
                            }
                        } else {
                            if (!got_video_key) {
                                av_packet_unref(pkt);
                                continue;
                            }
                        }
                    } else {
                        if (sec < start_sec) {
                            av_packet_unref(pkt);
                            continue;
                        }
                        if (common_base_us == AV_NOPTS_VALUE) {
                            common_base_us = pkt_us;
                        }
                    }

                    int64_t base_in_tb = av_rescale_q(common_base_us, AV_TIME_BASE_Q, in_st->time_base);
                    if (pkt->pts == AV_NOPTS_VALUE && pkt->dts == AV_NOPTS_VALUE) {
                        int64_t est_tb = av_rescale_q(pkt_us - common_base_us, AV_TIME_BASE_Q, in_st->time_base);
                        pkt->pts = est_tb >= 0 ? est_tb : 0;
                        pkt->dts = pkt->pts;
                    } else {
                        if (pkt->pts != AV_NOPTS_VALUE) pkt->pts = pkt->pts >= base_in_tb ? pkt->pts - base_in_tb : 0;
                        if (pkt->dts != AV_NOPTS_VALUE) pkt->dts = pkt->dts >= base_in_tb ? pkt->dts - base_in_tb : 0;
                        if (pkt->dts == AV_NOPTS_VALUE) pkt->dts = pkt->pts;
                        if (pkt->pts == AV_NOPTS_VALUE) pkt->pts = pkt->dts;
                    }

                    pkt->stream_index = out_idx;
                    pkt->pos = -1;
                    av_packet_rescale_ts(pkt, in_st->time_base, out_st->time_base);

                    if (last_dts[out_idx] != AV_NOPTS_VALUE && pkt->dts <= last_dts[out_idx]) {
                        pkt->dts = last_dts[out_idx] + 1;
                    }
                    if (pkt->pts < pkt->dts) {
                        pkt->pts = pkt->dts;
                    }
                    last_dts[out_idx] = pkt->dts;

                    if (av_interleaved_write_frame(out_ctx, pkt) >= 0) {
                        written_packets++;
                    }

                    int pct = (int)(((sec - start_sec) * 100.0) / total_dur);
                    native_bridge_report_progress(&bridge, pct);
                }
                av_packet_unref(pkt);
            }
            av_packet_free(&pkt);
            if (!cancelled && written_packets > 0) {
                av_write_trailer(out_ctx);
                native_bridge_report_progress(&bridge, 100);
                ok = JNI_TRUE;
            }
        }
    }

    if (out_ctx->pb) avio_closep(&out_ctx->pb);
    free(stream_map);
    free(last_dts);
    free(acc_us);
    avformat_free_context(out_ctx);
    avformat_close_input(&in_ctx);
    (*env)->ReleaseStringUTFChars(env, media_path, in_path);
    (*env)->ReleaseStringUTFChars(env, output_path, out_path);
    return ok;
}

/* ── 2. Join Videos (fast stream-copy if identical, else normalized transcode) ── */
typedef struct {
    enum AVCodecID v_codec;
    int width;
    int height;
    enum AVPixelFormat pix_fmt;
    int rot_deg;
    int has_audio;
    enum AVCodecID a_codec;
    int a_sr;
    int a_ch;
} JoinClipInfo;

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

    JoinClipInfo *clips = (JoinClipInfo *)calloc((size_t)count, sizeof(JoinClipInfo));
    if (!clips) {
        (*env)->ReleaseStringUTFChars(env, output_path, out_path);
        return JNI_FALSE;
    }

    int any_has_audio = 0;
    int probe_failed = 0;
    for (jsize i = 0; i < count; i++) {
        jstring jpath = (jstring)(*env)->GetObjectArrayElement(env, input_paths, i);
        if (!jpath) { probe_failed = 1; break; }
        const char *in_path = (*env)->GetStringUTFChars(env, jpath, NULL);
        if (!in_path) { (*env)->DeleteLocalRef(env, jpath); probe_failed = 1; break; }

        AVFormatContext *in_ctx = NULL;
        if (avformat_open_input(&in_ctx, in_path, NULL, NULL) < 0 ||
            avformat_find_stream_info(in_ctx, NULL) < 0) {
            if (in_ctx) avformat_close_input(&in_ctx);
            (*env)->ReleaseStringUTFChars(env, jpath, in_path);
            (*env)->DeleteLocalRef(env, jpath);
            probe_failed = 1;
            break;
        }
        int in_v = find_real_video_stream(in_ctx);
        int in_a = av_find_best_stream(in_ctx, AVMEDIA_TYPE_AUDIO, -1, -1, NULL, 0);
        if (in_v < 0) {
            avformat_close_input(&in_ctx);
            (*env)->ReleaseStringUTFChars(env, jpath, in_path);
            (*env)->DeleteLocalRef(env, jpath);
            probe_failed = 1;
            break;
        }
        AVStream *vs = in_ctx->streams[in_v];
        clips[i].v_codec = vs->codecpar->codec_id;
        clips[i].width = vs->codecpar->width;
        clips[i].height = vs->codecpar->height;
        clips[i].pix_fmt = (enum AVPixelFormat)vs->codecpar->format;
        clips[i].rot_deg = get_stream_rotation_deg(vs);
        clips[i].has_audio = (in_a >= 0) ? 1 : 0;
        if (in_a >= 0) {
            any_has_audio = 1;
            AVStream *as = in_ctx->streams[in_a];
            clips[i].a_codec = as->codecpar->codec_id;
            clips[i].a_sr = as->codecpar->sample_rate;
            clips[i].a_ch = as->codecpar->ch_layout.nb_channels;
        }
        avformat_close_input(&in_ctx);
        (*env)->ReleaseStringUTFChars(env, jpath, in_path);
        (*env)->DeleteLocalRef(env, jpath);
    }

    if (probe_failed) {
        free(clips);
        (*env)->ReleaseStringUTFChars(env, output_path, out_path);
        return JNI_FALSE;
    }

    int can_stream_copy = is_mp4_video_codec(clips[0].v_codec) &&
                          (!clips[0].has_audio || is_mp4_audio_codec(clips[0].a_codec));
    for (jsize i = 1; i < count && can_stream_copy; i++) {
        if (clips[i].v_codec != clips[0].v_codec ||
            clips[i].width != clips[0].width ||
            clips[i].height != clips[0].height ||
            clips[i].pix_fmt != clips[0].pix_fmt ||
            clips[i].rot_deg != clips[0].rot_deg ||
            clips[i].has_audio != clips[0].has_audio) {
            can_stream_copy = 0;
        } else if (clips[i].has_audio &&
                   (clips[i].a_codec != clips[0].a_codec ||
                    clips[i].a_sr != clips[0].a_sr ||
                    clips[i].a_ch != clips[0].a_ch)) {
            can_stream_copy = 0;
        }
    }

    AVFormatContext *out_ctx = NULL;
    if (avformat_alloc_output_context2(&out_ctx, NULL, "mp4", out_path) < 0 || !out_ctx) {
        free(clips);
        (*env)->ReleaseStringUTFChars(env, output_path, out_path);
        return JNI_FALSE;
    }

    jboolean ok = JNI_FALSE;
    int cancelled = 0;

    if (can_stream_copy) {
        int out_v_idx = -1, out_a_idx = -1;
        int64_t clip_offset_us = 0;
        int64_t last_v_dts = AV_NOPTS_VALUE, last_a_dts = AV_NOPTS_VALUE;
        int64_t written_packets = 0;
        int header_written = 0;
        int failed = 0;

        for (jsize i = 0; i < count && !cancelled && !failed; i++) {
            if (native_bridge_is_cancelled(&bridge)) { cancelled = 1; break; }
            jstring jpath = (jstring)(*env)->GetObjectArrayElement(env, input_paths, i);
            const char *in_path = jpath ? (*env)->GetStringUTFChars(env, jpath, NULL) : NULL;
            if (!in_path) { if (jpath) (*env)->DeleteLocalRef(env, jpath); failed = 1; break; }

            AVFormatContext *in_ctx = NULL;
            if (avformat_open_input(&in_ctx, in_path, NULL, NULL) < 0 ||
                avformat_find_stream_info(in_ctx, NULL) < 0) {
                if (in_ctx) avformat_close_input(&in_ctx);
                (*env)->ReleaseStringUTFChars(env, jpath, in_path);
                (*env)->DeleteLocalRef(env, jpath);
                failed = 1;
                break;
            }
            int in_v = find_real_video_stream(in_ctx);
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
                if (out_v_idx >= 0 && avio_open(&out_ctx->pb, out_path, AVIO_FLAG_WRITE) >= 0 &&
                    write_header_faststart(out_ctx) >= 0) {
                    header_written = 1;
                } else {
                    failed = 1;
                }
            }

            if (header_written && !failed) {
                AVPacket *pkt = av_packet_alloc();
                int64_t clip_base_us = AV_NOPTS_VALUE;
                int64_t max_v_end_us = clip_offset_us;
                int64_t max_a_end_us = clip_offset_us;

                while (pkt && av_read_frame(in_ctx, pkt) >= 0) {
                    if (native_bridge_is_cancelled(&bridge)) { cancelled = 1; av_packet_unref(pkt); break; }
                    int target_idx = -1;
                    if (pkt->stream_index == in_v && out_v_idx >= 0) target_idx = out_v_idx;
                    else if (pkt->stream_index == in_a && out_a_idx >= 0) target_idx = out_a_idx;

                    if (target_idx >= 0) {
                        AVStream *in_st = in_ctx->streams[pkt->stream_index];
                        AVStream *out_st = out_ctx->streams[target_idx];
                        int64_t raw_ts = (pkt->dts != AV_NOPTS_VALUE) ? pkt->dts : pkt->pts;
                        if (clip_base_us == AV_NOPTS_VALUE) {
                            clip_base_us = (raw_ts != AV_NOPTS_VALUE)
                                ? av_rescale_q(raw_ts, in_st->time_base, AV_TIME_BASE_Q)
                                : 0;
                        }
                        int64_t base_in_tb = av_rescale_q(clip_base_us, AV_TIME_BASE_Q, in_st->time_base);
                        if (pkt->pts != AV_NOPTS_VALUE) pkt->pts = pkt->pts >= base_in_tb ? pkt->pts - base_in_tb : 0;
                        if (pkt->dts != AV_NOPTS_VALUE) pkt->dts = pkt->dts >= base_in_tb ? pkt->dts - base_in_tb : 0;
                        if (pkt->dts == AV_NOPTS_VALUE) pkt->dts = pkt->pts != AV_NOPTS_VALUE ? pkt->pts : 0;
                        if (pkt->pts == AV_NOPTS_VALUE) pkt->pts = pkt->dts;

                        av_packet_rescale_ts(pkt, in_st->time_base, out_st->time_base);
                        int64_t off_out_tb = av_rescale_q(clip_offset_us, AV_TIME_BASE_Q, out_st->time_base);
                        pkt->pts += off_out_tb;
                        pkt->dts += off_out_tb;

                        int64_t *last_d = (target_idx == out_v_idx) ? &last_v_dts : &last_a_dts;
                        if (*last_d != AV_NOPTS_VALUE && pkt->dts <= *last_d) {
                            pkt->dts = *last_d + 1;
                        }
                        if (pkt->pts < pkt->dts) pkt->pts = pkt->dts;
                        *last_d = pkt->dts;

                        int64_t end_tb = pkt->pts + (pkt->duration > 0 ? pkt->duration : 1);
                        int64_t end_us = av_rescale_q(end_tb, out_st->time_base, AV_TIME_BASE_Q);
                        if (target_idx == out_v_idx && end_us > max_v_end_us) max_v_end_us = end_us;
                        if (target_idx == out_a_idx && end_us > max_a_end_us) max_a_end_us = end_us;

                        pkt->stream_index = target_idx;
                        pkt->pos = -1;
                        if (av_interleaved_write_frame(out_ctx, pkt) >= 0) {
                            written_packets++;
                        }
                    }
                    av_packet_unref(pkt);
                }
                av_packet_free(&pkt);
                clip_offset_us = (max_v_end_us > max_a_end_us) ? max_v_end_us : max_a_end_us;
            }
            avformat_close_input(&in_ctx);
            (*env)->ReleaseStringUTFChars(env, jpath, in_path);
            (*env)->DeleteLocalRef(env, jpath);
            native_bridge_report_progress(&bridge, ((i + 1) * 100) / count);
        }

        if (header_written && !cancelled && !failed && written_packets > 0) {
            av_write_trailer(out_ctx);
            ok = JNI_TRUE;
        }
    } else {
        // Normalized transcode path: common upright WxH from clip 0, 30fps H.264 + 44.1kHz stereo AAC
        int target_w = (clips[0].rot_deg == 90 || clips[0].rot_deg == 270) ? clips[0].height : clips[0].width;
        int target_h = (clips[0].rot_deg == 90 || clips[0].rot_deg == 270) ? clips[0].width : clips[0].height;
        if (target_w < 2) target_w = 1280;
        if (target_h < 2) target_h = 720;
        if (target_w > 1920 || target_h > 1920) {
            double sc = 1920.0 / (target_w > target_h ? target_w : target_h);
            target_w = (int)(target_w * sc);
            target_h = (int)(target_h * sc);
        }
        target_w &= ~1;
        target_h &= ~1;
        if (target_w < 2) target_w = 2;
        if (target_h < 2) target_h = 2;

        const AVCodec *v_enc = avcodec_find_encoder_by_name("h264_mediacodec");
        if (!v_enc) v_enc = avcodec_find_encoder(AV_CODEC_ID_MPEG4);
        AVCodecContext *v_enc_ctx = v_enc ? avcodec_alloc_context3(v_enc) : NULL;
        if (v_enc_ctx) {
            v_enc_ctx->width = target_w;
            v_enc_ctx->height = target_h;
            v_enc_ctx->pix_fmt = AV_PIX_FMT_YUV420P;
            v_enc_ctx->time_base = (AVRational){1, 30};
            v_enc_ctx->framerate = (AVRational){30, 1};
            v_enc_ctx->bit_rate = 4000000;
            if (out_ctx->oformat->flags & AVFMT_GLOBALHEADER) v_enc_ctx->flags |= AV_CODEC_FLAG_GLOBAL_HEADER;
            if (avcodec_open2(v_enc_ctx, v_enc, NULL) < 0) {
                avcodec_free_context(&v_enc_ctx);
                v_enc = avcodec_find_encoder(AV_CODEC_ID_MPEG4);
                v_enc_ctx = v_enc ? avcodec_alloc_context3(v_enc) : NULL;
                if (v_enc_ctx) {
                    v_enc_ctx->width = target_w;
                    v_enc_ctx->height = target_h;
                    v_enc_ctx->pix_fmt = AV_PIX_FMT_YUV420P;
                    v_enc_ctx->time_base = (AVRational){1, 30};
                    v_enc_ctx->framerate = (AVRational){30, 1};
                    v_enc_ctx->bit_rate = 4000000;
                    if (out_ctx->oformat->flags & AVFMT_GLOBALHEADER) v_enc_ctx->flags |= AV_CODEC_FLAG_GLOBAL_HEADER;
                    if (avcodec_open2(v_enc_ctx, v_enc, NULL) < 0) avcodec_free_context(&v_enc_ctx);
                }
            }
        }

        const AVCodec *a_enc = any_has_audio ? avcodec_find_encoder(AV_CODEC_ID_AAC) : NULL;
        AVCodecContext *a_enc_ctx = a_enc ? avcodec_alloc_context3(a_enc) : NULL;
        if (a_enc_ctx) {
            a_enc_ctx->sample_rate = 44100;
            av_channel_layout_default(&a_enc_ctx->ch_layout, 2);
            a_enc_ctx->sample_fmt = AV_SAMPLE_FMT_FLTP;
            a_enc_ctx->bit_rate = 192000;
            if (out_ctx->oformat->flags & AVFMT_GLOBALHEADER) a_enc_ctx->flags |= AV_CODEC_FLAG_GLOBAL_HEADER;
            if (avcodec_open2(a_enc_ctx, a_enc, NULL) < 0) avcodec_free_context(&a_enc_ctx);
        }

        AVStream *out_v = v_enc_ctx ? avformat_new_stream(out_ctx, NULL) : NULL;
        if (out_v) {
            avcodec_parameters_from_context(out_v->codecpar, v_enc_ctx);
            out_v->time_base = v_enc_ctx->time_base;
            out_v->avg_frame_rate = (AVRational){30, 1};
        }
        AVStream *out_a = (out_v && a_enc_ctx) ? avformat_new_stream(out_ctx, NULL) : NULL;
        if (out_a) {
            avcodec_parameters_from_context(out_a->codecpar, a_enc_ctx);
            out_a->time_base = (AVRational){1, 44100};
        }

        if (out_v && avio_open(&out_ctx->pb, out_path, AVIO_FLAG_WRITE) >= 0 &&
            write_header_faststart(out_ctx) >= 0) {
            int a_frame_size = (a_enc_ctx && a_enc_ctx->frame_size > 0) ? a_enc_ctx->frame_size : 1024;
            AVAudioFifo *a_fifo = a_enc_ctx ? av_audio_fifo_alloc(AV_SAMPLE_FMT_FLTP, 2, a_frame_size * 8) : NULL;
            AVPacket *out_pkt = av_packet_alloc();
            AVFrame *yuv_f = av_frame_alloc();
            AVFrame *a_out_f = av_frame_alloc();
            if (yuv_f) {
                yuv_f->format = AV_PIX_FMT_YUV420P;
                yuv_f->width = target_w;
                yuv_f->height = target_h;
            }
            int init_ok = (out_pkt && yuv_f && a_out_f && av_frame_get_buffer(yuv_f, 32) >= 0);

            int64_t total_v_pts = 0;
            int64_t total_a_pts = 0;
            int64_t written_v_pkts = 0;
            int64_t written_a_pkts = 0;
            int failed = init_ok ? 0 : 1;

            for (jsize i = 0; i < count && !cancelled && !failed; i++) {
                if (native_bridge_is_cancelled(&bridge)) { cancelled = 1; break; }
                jstring jpath = (jstring)(*env)->GetObjectArrayElement(env, input_paths, i);
                const char *in_path = jpath ? (*env)->GetStringUTFChars(env, jpath, NULL) : NULL;
                if (!in_path) { if (jpath) (*env)->DeleteLocalRef(env, jpath); failed = 1; break; }

                AVFormatContext *in_ctx = NULL;
                if (avformat_open_input(&in_ctx, in_path, NULL, NULL) < 0 ||
                    avformat_find_stream_info(in_ctx, NULL) < 0) {
                    if (in_ctx) avformat_close_input(&in_ctx);
                    (*env)->ReleaseStringUTFChars(env, jpath, in_path);
                    (*env)->DeleteLocalRef(env, jpath);
                    failed = 1;
                    break;
                }

                int in_v = find_real_video_stream(in_ctx);
                int in_a = av_find_best_stream(in_ctx, AVMEDIA_TYPE_AUDIO, -1, -1, NULL, 0);
                AVStream *vs = (in_v >= 0) ? in_ctx->streams[in_v] : NULL;
                const AVCodec *v_dec = vs ? avcodec_find_decoder(vs->codecpar->codec_id) : NULL;
                AVCodecContext *v_dec_ctx = v_dec ? avcodec_alloc_context3(v_dec) : NULL;

                int first_w = 0, first_h = 0;
                enum AVPixelFormat first_pf = AV_PIX_FMT_NONE;
                AVRational first_sar = {1, 1};
                if (!v_dec_ctx || avcodec_parameters_to_context(v_dec_ctx, vs->codecpar) < 0 ||
                    avcodec_open2(v_dec_ctx, v_dec, NULL) < 0 ||
                    !probe_first_video_frame(in_ctx, in_v, v_dec_ctx, &first_w, &first_h, &first_pf, &first_sar)) {
                    if (v_dec_ctx) avcodec_free_context(&v_dec_ctx);
                    avformat_close_input(&in_ctx);
                    (*env)->ReleaseStringUTFChars(env, jpath, in_path);
                    (*env)->DeleteLocalRef(env, jpath);
                    failed = 1;
                    break;
                }

                // Build video normalization graph: [rot,]fps=30,scale=W:H:force_original_aspect_ratio=decrease,pad=W:H:(ow-iw)/2:(oh-ih)/2,setsar=1
                AVFilterGraph *v_graph = avfilter_graph_alloc();
                AVFilterContext *v_src = NULL, *v_sink = NULL;
                char v_args[256];
                snprintf(v_args, sizeof(v_args),
                         "video_size=%dx%d:pix_fmt=%d:time_base=%d/%d:pixel_aspect=%d/%d",
                         first_w, first_h, first_pf,
                         vs->time_base.num, vs->time_base.den,
                         first_sar.num > 0 ? first_sar.num : 1,
                         first_sar.den > 0 ? first_sar.den : 1);
                const char *rot = get_display_rotation_filter(vs);
                char v_desc[512];
                if (rot) {
                    snprintf(v_desc, sizeof(v_desc),
                             "%s,fps=30,scale=%d:%d:force_original_aspect_ratio=decrease,pad=%d:%d:(ow-iw)/2:(oh-ih)/2,setsar=1",
                             rot, target_w, target_h, target_w, target_h);
                } else {
                    snprintf(v_desc, sizeof(v_desc),
                             "fps=30,scale=%d:%d:force_original_aspect_ratio=decrease,pad=%d:%d:(ow-iw)/2:(oh-ih)/2,setsar=1",
                             target_w, target_h, target_w, target_h);
                }

                AVFilterInOut *v_outputs = avfilter_inout_alloc();
                AVFilterInOut *v_inputs = avfilter_inout_alloc();
                int v_graph_ok = 0;
                if (v_graph && v_outputs && v_inputs &&
                    avfilter_graph_create_filter(&v_src, avfilter_get_by_name("buffer"), "in", v_args, NULL, v_graph) >= 0 &&
                    avfilter_graph_create_filter(&v_sink, avfilter_get_by_name("buffersink"), "out", NULL, NULL, v_graph) >= 0) {
                    v_outputs->name = av_strdup("in"); v_outputs->filter_ctx = v_src; v_outputs->pad_idx = 0; v_outputs->next = NULL;
                    v_inputs->name = av_strdup("out"); v_inputs->filter_ctx = v_sink; v_inputs->pad_idx = 0; v_inputs->next = NULL;
                    if (avfilter_graph_parse_ptr(v_graph, v_desc, &v_inputs, &v_outputs, NULL) >= 0 &&
                        avfilter_graph_config(v_graph, NULL) >= 0) {
                        v_graph_ok = 1;
                    }
                }
                avfilter_inout_free(&v_inputs);
                avfilter_inout_free(&v_outputs);

                // Optional audio decoder + resampler for this clip
                AVCodecContext *a_dec_ctx = NULL;
                SwrContext *a_swr = NULL;
                if (v_graph_ok && out_a && in_a >= 0) {
                    const AVCodec *a_dec = avcodec_find_decoder(in_ctx->streams[in_a]->codecpar->codec_id);
                    a_dec_ctx = a_dec ? avcodec_alloc_context3(a_dec) : NULL;
                    if (a_dec_ctx && avcodec_parameters_to_context(a_dec_ctx, in_ctx->streams[in_a]->codecpar) >= 0 &&
                        avcodec_open2(a_dec_ctx, a_dec, NULL) >= 0) {
                        int a_sr = a_dec_ctx->sample_rate > 0 ? a_dec_ctx->sample_rate : 44100;
                        AVChannelLayout in_ch = {0};
                        if (a_dec_ctx->ch_layout.nb_channels > 0) av_channel_layout_copy(&in_ch, &a_dec_ctx->ch_layout);
                        else av_channel_layout_default(&in_ch, 2);
                        if (swr_alloc_set_opts2(&a_swr, &a_enc_ctx->ch_layout, a_enc_ctx->sample_fmt, a_enc_ctx->sample_rate,
                                                &in_ch, a_dec_ctx->sample_fmt, a_sr, 0, NULL) < 0 ||
                            swr_init(a_swr) < 0) {
                            if (a_swr) swr_free(&a_swr);
                            avcodec_free_context(&a_dec_ctx);
                        }
                        av_channel_layout_uninit(&in_ch);
                    } else if (a_dec_ctx) {
                        avcodec_free_context(&a_dec_ctx);
                    }
                }

                if (!v_graph_ok) {
                    failed = 1;
                } else {
                    struct SwsContext *sws = NULL;
                    AVPacket *pkt = av_packet_alloc();
                    AVFrame *dec_f = av_frame_alloc();
                    AVFrame *filt_f = av_frame_alloc();
                    int64_t clip_v_frames = 0;
                    int64_t clip_a_samples = 0;

                    while (pkt && dec_f && filt_f && av_read_frame(in_ctx, pkt) >= 0) {
                        if (native_bridge_is_cancelled(&bridge)) { cancelled = 1; av_packet_unref(pkt); break; }
                        if (pkt->stream_index == in_v) {
                            if (avcodec_send_packet(v_dec_ctx, pkt) >= 0) {
                                while (avcodec_receive_frame(v_dec_ctx, dec_f) >= 0) {
                                    if (av_buffersrc_add_frame_flags(v_src, dec_f, AV_BUFFERSRC_FLAG_KEEP_REF) >= 0) {
                                        while (av_buffersink_get_frame(v_sink, filt_f) >= 0) {
                                            if (!sws) {
                                                sws = sws_getContext(filt_f->width, filt_f->height, filt_f->format,
                                                                     target_w, target_h, AV_PIX_FMT_YUV420P, SWS_BILINEAR, NULL, NULL, NULL);
                                            }
                                            if (sws) {
                                                av_frame_make_writable(yuv_f);
                                                sws_scale(sws, (const uint8_t *const *)filt_f->data, filt_f->linesize,
                                                          0, filt_f->height, yuv_f->data, yuv_f->linesize);
                                                yuv_f->pts = total_v_pts++;
                                                clip_v_frames++;
                                                encode_video_frame_to_out(v_enc_ctx, out_ctx, out_v, yuv_f, out_pkt, &written_v_pkts);
                                            }
                                            av_frame_unref(filt_f);
                                        }
                                    }
                                    av_frame_unref(dec_f);
                                }
                            }
                        } else if (pkt->stream_index == in_a && a_dec_ctx && a_swr && a_fifo) {
                            if (avcodec_send_packet(a_dec_ctx, pkt) >= 0) {
                                while (avcodec_receive_frame(a_dec_ctx, dec_f) >= 0) {
                                    int est = swr_get_out_samples(a_swr, dec_f->nb_samples);
                                    int max_out = est >= 0 ? est + 64 : 0;
                                    uint8_t **conv = NULL;
                                    if (max_out > 0 && av_samples_alloc_array_and_samples(&conv, NULL, 2, max_out, a_enc_ctx->sample_fmt, 0) >= 0) {
                                        int n = swr_convert(a_swr, conv, max_out, (const uint8_t **)dec_f->extended_data, dec_f->nb_samples);
                                        if (n > 0) {
                                            av_audio_fifo_write(a_fifo, (void **)conv, n);
                                            clip_a_samples += n;
                                        }
                                        av_freep(&conv[0]); av_freep(&conv);
                                    }
                                    while (av_audio_fifo_size(a_fifo) >= a_frame_size) {
                                        a_out_f->nb_samples = a_frame_size;
                                        av_channel_layout_copy(&a_out_f->ch_layout, &a_enc_ctx->ch_layout);
                                        a_out_f->format = a_enc_ctx->sample_fmt;
                                        a_out_f->sample_rate = a_enc_ctx->sample_rate;
                                        if (av_frame_get_buffer(a_out_f, 0) >= 0) {
                                            av_audio_fifo_read(a_fifo, (void **)a_out_f->data, a_frame_size);
                                            a_out_f->pts = total_a_pts; total_a_pts += a_frame_size;
                                            encode_audio_frame_to_out(a_enc_ctx, out_ctx, out_a, a_out_f, out_pkt, &written_a_pkts);
                                        }
                                        av_frame_unref(a_out_f);
                                    }
                                    av_frame_unref(dec_f);
                                }
                            }
                        }
                        av_packet_unref(pkt);
                    }

                    // Flush clip video decoder & filtergraph
                    if (!cancelled) {
                        avcodec_send_packet(v_dec_ctx, NULL);
                        while (avcodec_receive_frame(v_dec_ctx, dec_f) >= 0) {
                            av_buffersrc_add_frame_flags(v_src, dec_f, AV_BUFFERSRC_FLAG_KEEP_REF);
                            av_frame_unref(dec_f);
                        }
                        av_buffersrc_add_frame_flags(v_src, NULL, 0);
                        while (av_buffersink_get_frame(v_sink, filt_f) >= 0) {
                            if (!sws) {
                                sws = sws_getContext(filt_f->width, filt_f->height, filt_f->format,
                                                     target_w, target_h, AV_PIX_FMT_YUV420P, SWS_BILINEAR, NULL, NULL, NULL);
                            }
                            if (sws) {
                                av_frame_make_writable(yuv_f);
                                sws_scale(sws, (const uint8_t *const *)filt_f->data, filt_f->linesize,
                                          0, filt_f->height, yuv_f->data, yuv_f->linesize);
                                yuv_f->pts = total_v_pts++;
                                clip_v_frames++;
                                encode_video_frame_to_out(v_enc_ctx, out_ctx, out_v, yuv_f, out_pkt, &written_v_pkts);
                            }
                            av_frame_unref(filt_f);
                        }

                        // Flush clip audio decoder & swr
                        if (a_dec_ctx && a_swr && a_fifo) {
                            avcodec_send_packet(a_dec_ctx, NULL);
                            while (avcodec_receive_frame(a_dec_ctx, dec_f) >= 0) {
                                int est = swr_get_out_samples(a_swr, dec_f->nb_samples);
                                int max_out = est >= 0 ? est + 64 : 0;
                                uint8_t **conv = NULL;
                                if (max_out > 0 && av_samples_alloc_array_and_samples(&conv, NULL, 2, max_out, a_enc_ctx->sample_fmt, 0) >= 0) {
                                    int n = swr_convert(a_swr, conv, max_out, (const uint8_t **)dec_f->extended_data, dec_f->nb_samples);
                                    if (n > 0) { av_audio_fifo_write(a_fifo, (void **)conv, n); clip_a_samples += n; }
                                    av_freep(&conv[0]); av_freep(&conv);
                                }
                                av_frame_unref(dec_f);
                            }
                            int rem = swr_get_out_samples(a_swr, 0);
                            if (rem > 0) {
                                uint8_t **conv = NULL;
                                if (av_samples_alloc_array_and_samples(&conv, NULL, 2, rem + 64, a_enc_ctx->sample_fmt, 0) >= 0) {
                                    int n = swr_convert(a_swr, conv, rem + 64, NULL, 0);
                                    if (n > 0) { av_audio_fifo_write(a_fifo, (void **)conv, n); clip_a_samples += n; }
                                    av_freep(&conv[0]); av_freep(&conv);
                                }
                            }
                        }

                        // Pad silence if output has audio and this clip lacked audio (or was shorter than video)
                        if (out_a && a_fifo && clip_v_frames > 0) {
                            int64_t expected_a = (clip_v_frames * 44100) / 30;
                            int64_t missing = expected_a - clip_a_samples;
                            if (missing > 0) {
                                uint8_t **sil = NULL;
                                int chunk = 4096;
                                if (av_samples_alloc_array_and_samples(&sil, NULL, 2, chunk, a_enc_ctx->sample_fmt, 0) >= 0) {
                                    av_samples_set_silence(sil, 0, chunk, 2, a_enc_ctx->sample_fmt);
                                    while (missing > 0) {
                                        int w = (int)(missing > chunk ? chunk : missing);
                                        av_audio_fifo_write(a_fifo, (void **)sil, w);
                                        missing -= w;
                                    }
                                    av_freep(&sil[0]); av_freep(&sil);
                                }
                            }
                            while (av_audio_fifo_size(a_fifo) >= a_frame_size) {
                                a_out_f->nb_samples = a_frame_size;
                                av_channel_layout_copy(&a_out_f->ch_layout, &a_enc_ctx->ch_layout);
                                a_out_f->format = a_enc_ctx->sample_fmt;
                                a_out_f->sample_rate = a_enc_ctx->sample_rate;
                                if (av_frame_get_buffer(a_out_f, 0) >= 0) {
                                    av_audio_fifo_read(a_fifo, (void **)a_out_f->data, a_frame_size);
                                    a_out_f->pts = total_a_pts; total_a_pts += a_frame_size;
                                    encode_audio_frame_to_out(a_enc_ctx, out_ctx, out_a, a_out_f, out_pkt, &written_a_pkts);
                                }
                                av_frame_unref(a_out_f);
                            }
                        }
                    }

                    if (sws) sws_freeContext(sws);
                    av_frame_free(&filt_f);
                    av_frame_free(&dec_f);
                    av_packet_free(&pkt);
                }

                if (a_swr) swr_free(&a_swr);
                if (a_dec_ctx) avcodec_free_context(&a_dec_ctx);
                avfilter_graph_free(&v_graph);
                avcodec_free_context(&v_dec_ctx);
                avformat_close_input(&in_ctx);
                (*env)->ReleaseStringUTFChars(env, jpath, in_path);
                (*env)->DeleteLocalRef(env, jpath);
                native_bridge_report_progress(&bridge, ((i + 1) * 100) / count);
            }

            if (!cancelled && !failed) {
                encode_video_frame_to_out(v_enc_ctx, out_ctx, out_v, NULL, out_pkt, &written_v_pkts);
                if (out_a && a_enc_ctx && a_fifo) {
                    drain_audio_fifo_to_encoder(a_fifo, a_enc_ctx, out_ctx, out_a, a_out_f, out_pkt,
                                                a_frame_size, &total_a_pts, &written_a_pkts);
                    encode_audio_frame_to_out(a_enc_ctx, out_ctx, out_a, NULL, out_pkt, &written_a_pkts);
                }
                if (written_v_pkts > 0) {
                    av_write_trailer(out_ctx);
                    ok = JNI_TRUE;
                }
            }
            if (a_fifo) av_audio_fifo_free(a_fifo);
            av_frame_free(&a_out_f);
            av_frame_free(&yuv_f);
            av_packet_free(&out_pkt);
        }
        if (a_enc_ctx) avcodec_free_context(&a_enc_ctx);
        if (v_enc_ctx) avcodec_free_context(&v_enc_ctx);
    }

    if (out_ctx->pb) avio_closep(&out_ctx->pb);
    avformat_free_context(out_ctx);
    free(clips);
    (*env)->ReleaseStringUTFChars(env, output_path, out_path);
    return ok;
}

/* ── 3. Transform Video via libavfilter (Crop, Rotate, Speed + Optional Audio Filter) ── */
JNIEXPORT jboolean JNICALL
Java_za_kilowatch_ultimatefilemanager_media_FFmpegMediaHelper_nativeTransformVideoWithAudio(
    JNIEnv *env, jobject thiz,
    jstring media_path, jstring output_path,
    jstring vfilter_str, jstring afilter_str, jboolean mute_audio, jobject callback
) {
    const char *in_path = (*env)->GetStringUTFChars(env, media_path, NULL);
    const char *out_path = (*env)->GetStringUTFChars(env, output_path, NULL);
    const char *vfilter = (*env)->GetStringUTFChars(env, vfilter_str, NULL);
    const char *afilter = afilter_str ? (*env)->GetStringUTFChars(env, afilter_str, NULL) : NULL;
    if (!in_path || !out_path || !vfilter) {
        if (in_path) (*env)->ReleaseStringUTFChars(env, media_path, in_path);
        if (out_path) (*env)->ReleaseStringUTFChars(env, output_path, out_path);
        if (vfilter) (*env)->ReleaseStringUTFChars(env, vfilter_str, vfilter);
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
        (*env)->ReleaseStringUTFChars(env, vfilter_str, vfilter);
        if (afilter) (*env)->ReleaseStringUTFChars(env, afilter_str, afilter);
        return JNI_FALSE;
    }

    int v_idx = find_real_video_stream(in_ctx);
    int a_idx = mute_audio ? -1 : av_find_best_stream(in_ctx, AVMEDIA_TYPE_AUDIO, -1, -1, NULL, 0);
    if (v_idx < 0) {
        avformat_close_input(&in_ctx);
        (*env)->ReleaseStringUTFChars(env, media_path, in_path);
        (*env)->ReleaseStringUTFChars(env, output_path, out_path);
        (*env)->ReleaseStringUTFChars(env, vfilter_str, vfilter);
        if (afilter) (*env)->ReleaseStringUTFChars(env, afilter_str, afilter);
        return JNI_FALSE;
    }

    AVStream *in_v = in_ctx->streams[v_idx];
    const AVCodec *dec = avcodec_find_decoder(in_v->codecpar->codec_id);
    AVCodecContext *dec_ctx = dec ? avcodec_alloc_context3(dec) : NULL;
    jboolean ok = JNI_FALSE;

    int first_w = 0, first_h = 0;
    enum AVPixelFormat first_pix_fmt = AV_PIX_FMT_NONE;
    AVRational first_sar = {1, 1};

    if (dec_ctx && avcodec_parameters_to_context(dec_ctx, in_v->codecpar) >= 0 &&
        avcodec_open2(dec_ctx, dec, NULL) >= 0 &&
        probe_first_video_frame(in_ctx, v_idx, dec_ctx, &first_w, &first_h, &first_pix_fmt, &first_sar)) {

        // Prepend display rotation filter so portrait videos are always upright first
        const char *rot = get_display_rotation_filter(in_v);
        char full_vfilter[1024];
        if (rot && vfilter[0] != '\0') {
            snprintf(full_vfilter, sizeof(full_vfilter), "%s,%s", rot, vfilter);
        } else if (rot) {
            snprintf(full_vfilter, sizeof(full_vfilter), "%s", rot);
        } else if (vfilter[0] != '\0') {
            snprintf(full_vfilter, sizeof(full_vfilter), "%s", vfilter);
        } else {
            snprintf(full_vfilter, sizeof(full_vfilter), "null");
        }

        AVRational target_fps = av_guess_frame_rate(in_ctx, in_v, NULL);
        if (target_fps.num <= 0 || target_fps.den <= 0) {
            target_fps = (AVRational){30, 1};
        } else {
            double fps_d = av_q2d(target_fps);
            if (isnan(fps_d) || fps_d < 1.0) target_fps = (AVRational){30, 1};
            else if (fps_d > 60.0) target_fps = (AVRational){60, 1};
        }

        AVFilterGraph *graph = avfilter_graph_alloc();
        AVFilterContext *src_ctx = NULL, *sink_ctx = NULL;
        char args[256];
        snprintf(args, sizeof(args),
                 "video_size=%dx%d:pix_fmt=%d:time_base=%d/%d:pixel_aspect=%d/%d",
                 first_w, first_h, first_pix_fmt,
                 in_v->time_base.num, in_v->time_base.den,
                 first_sar.num > 0 ? first_sar.num : 1,
                 first_sar.den > 0 ? first_sar.den : 1);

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

            if (avfilter_graph_parse_ptr(graph, full_vfilter, &inputs, &outputs, NULL) >= 0 &&
                avfilter_graph_config(graph, NULL) >= 0) {

                int out_w = av_buffersink_get_w(sink_ctx) & ~1;
                int out_h = av_buffersink_get_h(sink_ctx) & ~1;
                if (out_w < 2) out_w = 2;
                if (out_h < 2) out_h = 2;
                AVRational sink_sar = av_buffersink_get_sample_aspect_ratio(sink_ctx);
                AVRational sink_tb = av_buffersink_get_time_base(sink_ctx);

                const AVCodec *enc = avcodec_find_encoder_by_name("h264_mediacodec");
                if (!enc) enc = avcodec_find_encoder(AV_CODEC_ID_MPEG4);
                AVCodecContext *enc_ctx = enc ? avcodec_alloc_context3(enc) : NULL;

                if (enc_ctx && avformat_alloc_output_context2(&out_ctx, NULL, "mp4", out_path) >= 0) {
                    enc_ctx->width = out_w;
                    enc_ctx->height = out_h;
                    enc_ctx->pix_fmt = AV_PIX_FMT_YUV420P;
                    enc_ctx->time_base = (AVRational){1, 90000};
                    enc_ctx->framerate = target_fps;
                    if (sink_sar.num > 0 && sink_sar.den > 0) enc_ctx->sample_aspect_ratio = sink_sar;
                    enc_ctx->bit_rate = 4000000;
                    if (out_ctx->oformat->flags & AVFMT_GLOBALHEADER) {
                        enc_ctx->flags |= AV_CODEC_FLAG_GLOBAL_HEADER;
                    }
                    if (avcodec_open2(enc_ctx, enc, NULL) < 0) {
                        avcodec_free_context(&enc_ctx);
                        enc = avcodec_find_encoder(AV_CODEC_ID_MPEG4);
                        enc_ctx = enc ? avcodec_alloc_context3(enc) : NULL;
                        if (enc_ctx) {
                            enc_ctx->width = out_w;
                            enc_ctx->height = out_h;
                            enc_ctx->pix_fmt = AV_PIX_FMT_YUV420P;
                            enc_ctx->time_base = (AVRational){1, 90000};
                            enc_ctx->framerate = target_fps;
                            if (sink_sar.num > 0 && sink_sar.den > 0) enc_ctx->sample_aspect_ratio = sink_sar;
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
                            out_v->avg_frame_rate = target_fps;
                        }

                        // Setup audio stream: transcode if afilter provided OR non-MP4 audio codec
                        int transcode_audio = 0;
                        AVStream *out_a = NULL;
                        AVCodecContext *a_dec_ctx = NULL;
                        AVCodecContext *a_enc_ctx = NULL;
                        AVFilterGraph *a_graph = NULL;
                        AVFilterContext *a_src_ctx = NULL, *a_sink_ctx = NULL;
                        SwrContext *a_swr = NULL;
                        AVAudioFifo *a_fifo = NULL;
                        int a_frame_size = 1024;

                        if (a_idx >= 0) {
                            AVStream *in_a = in_ctx->streams[a_idx];
                            transcode_audio = ((afilter && afilter[0] != '\0') || !is_mp4_audio_codec(in_a->codecpar->codec_id)) ? 1 : 0;
                            if (transcode_audio) {
                                const AVCodec *a_dec = avcodec_find_decoder(in_a->codecpar->codec_id);
                                const AVCodec *a_enc = avcodec_find_encoder(AV_CODEC_ID_AAC);
                                a_dec_ctx = a_dec ? avcodec_alloc_context3(a_dec) : NULL;
                                a_enc_ctx = a_enc ? avcodec_alloc_context3(a_enc) : NULL;
                                if (a_dec_ctx && a_enc_ctx &&
                                    avcodec_parameters_to_context(a_dec_ctx, in_a->codecpar) >= 0 &&
                                    avcodec_open2(a_dec_ctx, a_dec, NULL) >= 0) {
                                    a_enc_ctx->sample_rate = 44100;
                                    av_channel_layout_default(&a_enc_ctx->ch_layout, 2);
                                    a_enc_ctx->sample_fmt = AV_SAMPLE_FMT_FLTP;
                                    a_enc_ctx->bit_rate = 192000;
                                    if (out_ctx->oformat->flags & AVFMT_GLOBALHEADER) a_enc_ctx->flags |= AV_CODEC_FLAG_GLOBAL_HEADER;
                                    if (avcodec_open2(a_enc_ctx, a_enc, NULL) >= 0) {
                                        out_a = avformat_new_stream(out_ctx, NULL);
                                        if (out_a) {
                                            avcodec_parameters_from_context(out_a->codecpar, a_enc_ctx);
                                            out_a->time_base = (AVRational){1, a_enc_ctx->sample_rate};
                                            a_frame_size = a_enc_ctx->frame_size > 0 ? a_enc_ctx->frame_size : 1024;
                                            a_fifo = av_audio_fifo_alloc(a_enc_ctx->sample_fmt, 2, a_frame_size * 8);
                                        }
                                    }
                                }
                                if (!out_a || !a_fifo) {
                                    // Could not initialize audio transcoder -> drop audio cleanly
                                    if (a_fifo) { av_audio_fifo_free(a_fifo); a_fifo = NULL; }
                                    if (a_enc_ctx) avcodec_free_context(&a_enc_ctx);
                                    if (a_dec_ctx) avcodec_free_context(&a_dec_ctx);
                                    transcode_audio = 0;
                                    a_idx = -1;
                                }
                            } else {
                                out_a = avformat_new_stream(out_ctx, NULL);
                                if (out_a) {
                                    avcodec_parameters_copy(out_a->codecpar, in_a->codecpar);
                                    out_a->codecpar->codec_tag = 0;
                                }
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
                            AVFrame *a_dec_f = av_frame_alloc();
                            AVFrame *a_filt_f = av_frame_alloc();
                            AVFrame *a_out_f = av_frame_alloc();
                            if (yuv_f) {
                                yuv_f->format = AV_PIX_FMT_YUV420P;
                                yuv_f->width = out_w;
                                yuv_f->height = out_h;
                            }
                            int buf_ok = (pkt && out_pkt && dec_f && filt_f && yuv_f && a_dec_f && a_filt_f && a_out_f &&
                                          av_frame_get_buffer(yuv_f, 32) >= 0);

                            int64_t total_us = in_ctx->duration > 0 ? in_ctx->duration : 0;
                            int64_t container_start_us = (in_ctx->start_time != AV_NOPTS_VALUE) ? in_ctx->start_time : 0;
                            int64_t first_v_out_pts = AV_NOPTS_VALUE;
                            int64_t last_v_pts = AV_NOPTS_VALUE;
                            int64_t frame_step_90k = av_rescale_q(1, av_inv_q(target_fps), enc_ctx->time_base);
                            if (frame_step_90k <= 0) frame_step_90k = 3000;
                            int64_t written_v_packets = 0;
                            int64_t written_a_packets = 0;
                            int64_t first_a_ts = AV_NOPTS_VALUE;
                            int64_t last_a_dts = AV_NOPTS_VALUE;
                            int64_t a_next_pts = 0;
                            int a_graph_failed = 0;
                            int cancelled = buf_ok ? 0 : 1;

                            // Helper macro-style inline logic for emitting filtered video frames
                            while (!cancelled && av_read_frame(in_ctx, pkt) >= 0) {
                                if (native_bridge_is_cancelled(&bridge)) { cancelled = 1; av_packet_unref(pkt); break; }
                                if (pkt->stream_index == v_idx) {
                                    if (total_us > 0 && pkt->pts != AV_NOPTS_VALUE) {
                                        int64_t cur_us = av_rescale_q(pkt->pts, in_v->time_base, AV_TIME_BASE_Q) - container_start_us;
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
                                                        int64_t pts;
                                                        if (filt_f->pts != AV_NOPTS_VALUE) {
                                                            int64_t scaled = av_rescale_q(filt_f->pts, sink_tb, enc_ctx->time_base);
                                                            if (first_v_out_pts == AV_NOPTS_VALUE) first_v_out_pts = scaled;
                                                            pts = scaled - first_v_out_pts;
                                                            if (pts < 0) pts = 0;
                                                        } else {
                                                            pts = (last_v_pts == AV_NOPTS_VALUE) ? 0 : (last_v_pts + frame_step_90k);
                                                        }
                                                        if (last_v_pts != AV_NOPTS_VALUE && pts <= last_v_pts) {
                                                            pts = last_v_pts + 1;
                                                        }
                                                        last_v_pts = pts;
                                                        yuv_f->pts = pts;
                                                        encode_video_frame_to_out(enc_ctx, out_ctx, out_v, yuv_f, out_pkt, &written_v_packets);
                                                    }
                                                    av_frame_unref(filt_f);
                                                }
                                            }
                                            av_frame_unref(dec_f);
                                        }
                                    }
                                } else if (pkt->stream_index == a_idx && out_a) {
                                    if (transcode_audio && a_dec_ctx && a_enc_ctx && a_fifo) {
                                        if (avcodec_send_packet(a_dec_ctx, pkt) >= 0) {
                                            while (avcodec_receive_frame(a_dec_ctx, a_dec_f) >= 0) {
                                                // Delay audio filtergraph init until first decoded audio frame
                                                if (!a_graph && !a_graph_failed) {
                                                    a_graph = avfilter_graph_alloc();
                                                    char ch_desc[64] = "stereo";
                                                    if (a_dec_f->ch_layout.nb_channels > 0) {
                                                        av_channel_layout_describe(&a_dec_f->ch_layout, ch_desc, sizeof(ch_desc));
                                                    }
                                                    int a_sr = a_dec_f->sample_rate > 0 ? a_dec_f->sample_rate : 44100;
                                                    const char *sf_name = av_get_sample_fmt_name((enum AVSampleFormat)a_dec_f->format);
                                                    if (!sf_name) sf_name = "fltp";
                                                    char a_args[256];
                                                    snprintf(a_args, sizeof(a_args),
                                                             "time_base=1/%d:sample_rate=%d:sample_fmt=%s:channel_layout=%s",
                                                             a_sr, a_sr, sf_name, ch_desc);
                                                    AVFilterInOut *ao = avfilter_inout_alloc();
                                                    AVFilterInOut *ai = avfilter_inout_alloc();
                                                    const char *af_desc = (afilter && afilter[0] != '\0') ? afilter : "anull";
                                                    if (a_graph && ao && ai &&
                                                        avfilter_graph_create_filter(&a_src_ctx, avfilter_get_by_name("abuffer"), "in", a_args, NULL, a_graph) >= 0 &&
                                                        avfilter_graph_create_filter(&a_sink_ctx, avfilter_get_by_name("abuffersink"), "out", NULL, NULL, a_graph) >= 0) {
                                                        ao->name = av_strdup("in"); ao->filter_ctx = a_src_ctx; ao->pad_idx = 0; ao->next = NULL;
                                                        ai->name = av_strdup("out"); ai->filter_ctx = a_sink_ctx; ai->pad_idx = 0; ai->next = NULL;
                                                        if (avfilter_graph_parse_ptr(a_graph, af_desc, &ai, &ao, NULL) < 0 ||
                                                            avfilter_graph_config(a_graph, NULL) < 0) {
                                                            avfilter_graph_free(&a_graph);
                                                            a_src_ctx = NULL; a_sink_ctx = NULL;
                                                            a_graph_failed = 1;
                                                        }
                                                    } else {
                                                        avfilter_graph_free(&a_graph);
                                                        a_src_ctx = NULL; a_sink_ctx = NULL;
                                                        a_graph_failed = 1;
                                                    }
                                                    avfilter_inout_free(&ai);
                                                    avfilter_inout_free(&ao);
                                                }
                                                if (a_src_ctx && a_sink_ctx &&
                                                    av_buffersrc_add_frame_flags(a_src_ctx, a_dec_f, AV_BUFFERSRC_FLAG_KEEP_REF) >= 0) {
                                                    while (av_buffersink_get_frame(a_sink_ctx, a_filt_f) >= 0) {
                                                        if (!a_swr) {
                                                            int f_sr = a_filt_f->sample_rate > 0 ? a_filt_f->sample_rate : 44100;
                                                            if (swr_alloc_set_opts2(&a_swr, &a_enc_ctx->ch_layout, a_enc_ctx->sample_fmt, a_enc_ctx->sample_rate,
                                                                                    &a_filt_f->ch_layout, a_filt_f->format, f_sr, 0, NULL) < 0 ||
                                                                !a_swr || swr_init(a_swr) < 0) {
                                                                if (a_swr) swr_free(&a_swr);
                                                                av_frame_unref(a_filt_f);
                                                                break;
                                                            }
                                                        }
                                                        int est = swr_get_out_samples(a_swr, a_filt_f->nb_samples);
                                                        int max_out = est >= 0 ? est + 64 : 0;
                                                        uint8_t **conv = NULL;
                                                        if (max_out > 0 && av_samples_alloc_array_and_samples(&conv, NULL, 2, max_out, a_enc_ctx->sample_fmt, 0) >= 0) {
                                                            int n = swr_convert(a_swr, conv, max_out, (const uint8_t **)a_filt_f->extended_data, a_filt_f->nb_samples);
                                                            if (n > 0) av_audio_fifo_write(a_fifo, (void **)conv, n);
                                                            av_freep(&conv[0]); av_freep(&conv);
                                                        }
                                                        while (av_audio_fifo_size(a_fifo) >= a_frame_size) {
                                                            a_out_f->nb_samples = a_frame_size;
                                                            av_channel_layout_copy(&a_out_f->ch_layout, &a_enc_ctx->ch_layout);
                                                            a_out_f->format = a_enc_ctx->sample_fmt;
                                                            a_out_f->sample_rate = a_enc_ctx->sample_rate;
                                                            if (av_frame_get_buffer(a_out_f, 0) >= 0) {
                                                                av_audio_fifo_read(a_fifo, (void **)a_out_f->data, a_frame_size);
                                                                a_out_f->pts = a_next_pts; a_next_pts += a_frame_size;
                                                                encode_audio_frame_to_out(a_enc_ctx, out_ctx, out_a, a_out_f, out_pkt, &written_a_packets);
                                                            }
                                                            av_frame_unref(a_out_f);
                                                        }
                                                        av_frame_unref(a_filt_f);
                                                    }
                                                }
                                                av_frame_unref(a_dec_f);
                                            }
                                        }
                                    } else {
                                        // Stream copy audio with start_time rebasing
                                        AVStream *in_a = in_ctx->streams[a_idx];
                                        int64_t raw_ts = (pkt->dts != AV_NOPTS_VALUE) ? pkt->dts : pkt->pts;
                                        if (first_a_ts == AV_NOPTS_VALUE) {
                                            first_a_ts = (raw_ts != AV_NOPTS_VALUE) ? raw_ts : 0;
                                        }
                                        if (pkt->pts != AV_NOPTS_VALUE) pkt->pts = pkt->pts >= first_a_ts ? pkt->pts - first_a_ts : 0;
                                        if (pkt->dts != AV_NOPTS_VALUE) pkt->dts = pkt->dts >= first_a_ts ? pkt->dts - first_a_ts : 0;
                                        if (pkt->dts == AV_NOPTS_VALUE) pkt->dts = pkt->pts != AV_NOPTS_VALUE ? pkt->pts : 0;
                                        if (pkt->pts == AV_NOPTS_VALUE) pkt->pts = pkt->dts;
                                        pkt->stream_index = out_a->index;
                                        pkt->pos = -1;
                                        av_packet_rescale_ts(pkt, in_a->time_base, out_a->time_base);
                                        if (last_a_dts != AV_NOPTS_VALUE && pkt->dts <= last_a_dts) pkt->dts = last_a_dts + 1;
                                        if (pkt->pts < pkt->dts) pkt->pts = pkt->dts;
                                        last_a_dts = pkt->dts;
                                        av_interleaved_write_frame(out_ctx, pkt);
                                    }
                                }
                                av_packet_unref(pkt);
                            }

                            if (!cancelled) {
                                // Flush video decoder -> video filtergraph -> video encoder
                                avcodec_send_packet(dec_ctx, NULL);
                                while (avcodec_receive_frame(dec_ctx, dec_f) >= 0) {
                                    av_buffersrc_add_frame_flags(src_ctx, dec_f, AV_BUFFERSRC_FLAG_KEEP_REF);
                                    av_frame_unref(dec_f);
                                }
                                av_buffersrc_add_frame_flags(src_ctx, NULL, 0);
                                while (av_buffersink_get_frame(sink_ctx, filt_f) >= 0) {
                                    if (!sws) {
                                        sws = sws_getContext(filt_f->width, filt_f->height, filt_f->format,
                                                             out_w, out_h, AV_PIX_FMT_YUV420P, SWS_BILINEAR, NULL, NULL, NULL);
                                    }
                                    if (sws) {
                                        av_frame_make_writable(yuv_f);
                                        sws_scale(sws, (const uint8_t *const *)filt_f->data, filt_f->linesize,
                                                  0, filt_f->height, yuv_f->data, yuv_f->linesize);
                                        int64_t pts;
                                        if (filt_f->pts != AV_NOPTS_VALUE) {
                                            int64_t scaled = av_rescale_q(filt_f->pts, sink_tb, enc_ctx->time_base);
                                            if (first_v_out_pts == AV_NOPTS_VALUE) first_v_out_pts = scaled;
                                            pts = scaled - first_v_out_pts;
                                            if (pts < 0) pts = 0;
                                        } else {
                                            pts = (last_v_pts == AV_NOPTS_VALUE) ? 0 : (last_v_pts + frame_step_90k);
                                        }
                                        if (last_v_pts != AV_NOPTS_VALUE && pts <= last_v_pts) pts = last_v_pts + 1;
                                        last_v_pts = pts;
                                        yuv_f->pts = pts;
                                        encode_video_frame_to_out(enc_ctx, out_ctx, out_v, yuv_f, out_pkt, &written_v_packets);
                                    }
                                    av_frame_unref(filt_f);
                                }
                                encode_video_frame_to_out(enc_ctx, out_ctx, out_v, NULL, out_pkt, &written_v_packets);

                                // Flush audio transcoder chain if active
                                if (transcode_audio && out_a && a_dec_ctx && a_enc_ctx && a_fifo) {
                                    avcodec_send_packet(a_dec_ctx, NULL);
                                    while (avcodec_receive_frame(a_dec_ctx, a_dec_f) >= 0) {
                                        if (a_src_ctx) av_buffersrc_add_frame_flags(a_src_ctx, a_dec_f, AV_BUFFERSRC_FLAG_KEEP_REF);
                                        av_frame_unref(a_dec_f);
                                    }
                                    if (a_src_ctx && a_sink_ctx) {
                                        av_buffersrc_add_frame_flags(a_src_ctx, NULL, 0);
                                        while (av_buffersink_get_frame(a_sink_ctx, a_filt_f) >= 0) {
                                            if (a_swr) {
                                                int est = swr_get_out_samples(a_swr, a_filt_f->nb_samples);
                                                int max_out = est >= 0 ? est + 64 : 0;
                                                uint8_t **conv = NULL;
                                                if (max_out > 0 && av_samples_alloc_array_and_samples(&conv, NULL, 2, max_out, a_enc_ctx->sample_fmt, 0) >= 0) {
                                                    int n = swr_convert(a_swr, conv, max_out, (const uint8_t **)a_filt_f->extended_data, a_filt_f->nb_samples);
                                                    if (n > 0) av_audio_fifo_write(a_fifo, (void **)conv, n);
                                                    av_freep(&conv[0]); av_freep(&conv);
                                                }
                                            }
                                            av_frame_unref(a_filt_f);
                                        }
                                    }
                                    if (a_swr) {
                                        int rem = swr_get_out_samples(a_swr, 0);
                                        if (rem > 0) {
                                            uint8_t **conv = NULL;
                                            if (av_samples_alloc_array_and_samples(&conv, NULL, 2, rem + 64, a_enc_ctx->sample_fmt, 0) >= 0) {
                                                int n = swr_convert(a_swr, conv, rem + 64, NULL, 0);
                                                if (n > 0) av_audio_fifo_write(a_fifo, (void **)conv, n);
                                                av_freep(&conv[0]); av_freep(&conv);
                                            }
                                        }
                                    }
                                    drain_audio_fifo_to_encoder(a_fifo, a_enc_ctx, out_ctx, out_a, a_out_f, out_pkt,
                                                                a_frame_size, &a_next_pts, &written_a_packets);
                                    encode_audio_frame_to_out(a_enc_ctx, out_ctx, out_a, NULL, out_pkt, &written_a_packets);
                                }

                                if (written_v_packets > 0) {
                                    av_write_trailer(out_ctx);
                                    native_bridge_report_progress(&bridge, 100);
                                    ok = JNI_TRUE;
                                }
                            }
                            if (sws) sws_freeContext(sws);
                            av_frame_free(&a_out_f);
                            av_frame_free(&a_filt_f);
                            av_frame_free(&a_dec_f);
                            av_frame_free(&yuv_f);
                            av_frame_free(&filt_f);
                            av_frame_free(&dec_f);
                            av_packet_free(&out_pkt);
                            av_packet_free(&pkt);
                        }
                        if (a_swr) swr_free(&a_swr);
                        if (a_graph) avfilter_graph_free(&a_graph);
                        if (a_fifo) av_audio_fifo_free(a_fifo);
                        if (a_enc_ctx) avcodec_free_context(&a_enc_ctx);
                        if (a_dec_ctx) avcodec_free_context(&a_dec_ctx);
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
    if (afilter) (*env)->ReleaseStringUTFChars(env, afilter_str, afilter);
    return ok;
}

/* ── 4. Video to GIF via libavfilter palettegen/paletteuse + ff_gif_encoder ── */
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

    int v_idx = find_real_video_stream(in_ctx);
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

    int first_w = 0, first_h = 0;
    enum AVPixelFormat first_pix_fmt = AV_PIX_FMT_NONE;
    AVRational first_sar = {1, 1};

    if (dec_ctx && avcodec_parameters_to_context(dec_ctx, in_v->codecpar) >= 0 &&
        avcodec_open2(dec_ctx, dec, NULL) >= 0 &&
        probe_first_video_frame(in_ctx, v_idx, dec_ctx, &first_w, &first_h, &first_pix_fmt, &first_sar)) {

        int out_fps = fps > 0 ? fps : 10;
        int out_w_req = target_w > 0 ? (target_w & ~1) : 480;
        if (out_w_req < 2) out_w_req = 480;

        AVFilterGraph *graph = avfilter_graph_alloc();
        AVFilterContext *src_ctx = NULL, *sink_ctx = NULL;
        char args[256];
        snprintf(args, sizeof(args),
                 "video_size=%dx%d:pix_fmt=%d:time_base=%d/%d:pixel_aspect=%d/%d",
                 first_w, first_h, first_pix_fmt,
                 in_v->time_base.num, in_v->time_base.den,
                 first_sar.num > 0 ? first_sar.num : 1,
                 first_sar.den > 0 ? first_sar.den : 1);

        const char *rot = get_display_rotation_filter(in_v);
        char gif_filter[512];
        if (rot) {
            snprintf(gif_filter, sizeof(gif_filter),
                     "%s,fps=%d,scale=%d:-1:flags=lanczos,split[s0][s1];[s0]palettegen=stats_mode=diff[p];[s1][p]paletteuse=dither=bayer",
                     rot, out_fps, out_w_req);
        } else {
            snprintf(gif_filter, sizeof(gif_filter),
                     "fps=%d,scale=%d:-1:flags=lanczos,split[s0][s1];[s0]palettegen=stats_mode=diff[p];[s1][p]paletteuse=dither=bayer",
                     out_fps, out_w_req);
        }

        AVFilterInOut *outputs = avfilter_inout_alloc();
        AVFilterInOut *inputs = avfilter_inout_alloc();

        if (graph && outputs && inputs &&
            avfilter_graph_create_filter(&src_ctx, avfilter_get_by_name("buffer"), "in", args, NULL, graph) >= 0 &&
            avfilter_graph_create_filter(&sink_ctx, avfilter_get_by_name("buffersink"), "out", NULL, NULL, graph) >= 0) {
            outputs->name = av_strdup("in"); outputs->filter_ctx = src_ctx; outputs->pad_idx = 0; outputs->next = NULL;
            inputs->name = av_strdup("out"); inputs->filter_ctx = sink_ctx; inputs->pad_idx = 0; inputs->next = NULL;

            if (avfilter_graph_parse_ptr(graph, gif_filter, &inputs, &outputs, NULL) >= 0 &&
                avfilter_graph_config(graph, NULL) >= 0) {
                int out_w = av_buffersink_get_w(sink_ctx);
                int out_h = av_buffersink_get_h(sink_ctx);
                if (out_w < 2) out_w = out_w_req;
                if (out_h < 2) out_h = (int)((double)first_h * out_w / (first_w > 0 ? first_w : 1));
                if (out_h < 2) out_h = 2;

                const AVCodec *enc = avcodec_find_encoder(AV_CODEC_ID_GIF);
                AVCodecContext *enc_ctx = enc ? avcodec_alloc_context3(enc) : NULL;
                if (enc_ctx && avformat_alloc_output_context2(&out_ctx, NULL, "gif", out_path) >= 0) {
                    enc_ctx->width = out_w;
                    enc_ctx->height = out_h;
                    enc_ctx->pix_fmt = AV_PIX_FMT_PAL8;
                    enc_ctx->time_base = (AVRational){1, out_fps};
                    AVStream *out_st = avformat_new_stream(out_ctx, NULL);
                    if (out_st && avcodec_open2(enc_ctx, enc, NULL) >= 0 &&
                        avcodec_parameters_from_context(out_st->codecpar, enc_ctx) >= 0 &&
                        avio_open(&out_ctx->pb, out_path, AVIO_FLAG_WRITE) >= 0 &&
                        avformat_write_header(out_ctx, NULL) >= 0) {

                        int64_t container_start_us = (in_ctx->start_time != AV_NOPTS_VALUE) ? in_ctx->start_time : 0;
                        if (start_sec > 0.0) {
                            int64_t seek_target = container_start_us + (int64_t)(start_sec * AV_TIME_BASE);
                            av_seek_frame(in_ctx, -1, seek_target, AVSEEK_FLAG_BACKWARD);
                            avcodec_flush_buffers(dec_ctx);
                        }

                        AVPacket *pkt = av_packet_alloc();
                        AVPacket *out_pkt = av_packet_alloc();
                        AVFrame *dec_f = av_frame_alloc();
                        AVFrame *filt_f = av_frame_alloc();
                        double dur = (end_sec > start_sec) ? (end_sec - start_sec) : 10.0;
                        if (dur <= 0.0) dur = 1.0;
                        int64_t gif_pts = 0;
                        int64_t written_gif_frames = 0;
                        int reached_end = 0;
                        int cancelled = (!pkt || !out_pkt || !dec_f || !filt_f) ? 1 : 0;

                        while (!cancelled && !reached_end && av_read_frame(in_ctx, pkt) >= 0) {
                            if (native_bridge_is_cancelled(&bridge)) { cancelled = 1; av_packet_unref(pkt); break; }
                            if (pkt->stream_index == v_idx && avcodec_send_packet(dec_ctx, pkt) >= 0) {
                                while (avcodec_receive_frame(dec_ctx, dec_f) >= 0) {
                                    int64_t frame_us = (dec_f->pts != AV_NOPTS_VALUE)
                                        ? av_rescale_q(dec_f->pts, in_v->time_base, AV_TIME_BASE_Q)
                                        : container_start_us;
                                    double sec = (double)(frame_us - container_start_us) / (double)AV_TIME_BASE;
                                    if (end_sec > start_sec && sec > end_sec) {
                                        reached_end = 1;
                                        av_frame_unref(dec_f);
                                        break;
                                    }
                                    if (sec >= start_sec) {
                                        av_buffersrc_add_frame_flags(src_ctx, dec_f, AV_BUFFERSRC_FLAG_KEEP_REF);
                                        while (av_buffersink_get_frame(sink_ctx, filt_f) >= 0) {
                                            filt_f->pts = gif_pts++;
                                            encode_video_frame_to_out(enc_ctx, out_ctx, out_st, filt_f, out_pkt, &written_gif_frames);
                                            av_frame_unref(filt_f);
                                        }
                                        int pct = (int)(((sec - start_sec) * 80.0) / dur);
                                        if (pct > 80) pct = 80;
                                        native_bridge_report_progress(&bridge, pct);
                                    }
                                    av_frame_unref(dec_f);
                                }
                            }
                            av_packet_unref(pkt);
                        }

                        if (!cancelled) {
                            if (!reached_end) {
                                avcodec_send_packet(dec_ctx, NULL);
                                while (avcodec_receive_frame(dec_ctx, dec_f) >= 0) {
                                    int64_t frame_us = (dec_f->pts != AV_NOPTS_VALUE)
                                        ? av_rescale_q(dec_f->pts, in_v->time_base, AV_TIME_BASE_Q)
                                        : container_start_us;
                                    double sec = (double)(frame_us - container_start_us) / (double)AV_TIME_BASE;
                                    if (sec >= start_sec && !(end_sec > start_sec && sec > end_sec)) {
                                        av_buffersrc_add_frame_flags(src_ctx, dec_f, AV_BUFFERSRC_FLAG_KEEP_REF);
                                    }
                                    av_frame_unref(dec_f);
                                }
                            }
                            // Flush palettegen/paletteuse filtergraph
                            av_buffersrc_add_frame_flags(src_ctx, NULL, 0);
                            while (av_buffersink_get_frame(sink_ctx, filt_f) >= 0) {
                                if (native_bridge_is_cancelled(&bridge)) { cancelled = 1; av_frame_unref(filt_f); break; }
                                filt_f->pts = gif_pts++;
                                encode_video_frame_to_out(enc_ctx, out_ctx, out_st, filt_f, out_pkt, &written_gif_frames);
                                av_frame_unref(filt_f);
                            }
                            if (!cancelled) {
                                encode_video_frame_to_out(enc_ctx, out_ctx, out_st, NULL, out_pkt, &written_gif_frames);
                                if (written_gif_frames > 0) {
                                    av_write_trailer(out_ctx);
                                    native_bridge_report_progress(&bridge, 100);
                                    ok = JNI_TRUE;
                                }
                            }
                        }

                        av_frame_free(&filt_f);
                        av_frame_free(&dec_f);
                        av_packet_free(&out_pkt);
                        av_packet_free(&pkt);
                    }
                    if (out_ctx->pb) avio_closep(&out_ctx->pb);
                    avformat_free_context(out_ctx);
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
    return ok;
}

/* ── 5. Join Audio (decode/resample all inputs -> AAC .m4a) ─────────────── */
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
            write_header_faststart(out_ctx) >= 0) {

            int frame_size = enc_ctx->frame_size > 0 ? enc_ctx->frame_size : 1024;
            AVAudioFifo *fifo = av_audio_fifo_alloc(enc_ctx->sample_fmt, 2, frame_size * 4);
            AVPacket *out_pkt = av_packet_alloc();
            AVFrame *out_f = av_frame_alloc();
            int64_t next_pts = 0;
            int64_t written_packets = 0;
            int cancelled = (!fifo || !out_pkt || !out_f) ? 1 : 0;
            int failed = 0;

            for (jsize i = 0; i < count && !cancelled && !failed; i++) {
                jstring jpath = (jstring)(*env)->GetObjectArrayElement(env, input_paths, i);
                if (!jpath) { failed = 1; break; }
                const char *in_path = (*env)->GetStringUTFChars(env, jpath, NULL);
                if (!in_path) { (*env)->DeleteLocalRef(env, jpath); failed = 1; break; }

                AVFormatContext *in_ctx = NULL;
                if (avformat_open_input(&in_ctx, in_path, NULL, NULL) < 0 ||
                    avformat_find_stream_info(in_ctx, NULL) < 0) {
                    if (in_ctx) avformat_close_input(&in_ctx);
                    (*env)->ReleaseStringUTFChars(env, jpath, in_path);
                    (*env)->DeleteLocalRef(env, jpath);
                    failed = 1;
                    break;
                }

                int a_idx = av_find_best_stream(in_ctx, AVMEDIA_TYPE_AUDIO, -1, -1, NULL, 0);
                if (a_idx < 0) {
                    avformat_close_input(&in_ctx);
                    (*env)->ReleaseStringUTFChars(env, jpath, in_path);
                    (*env)->DeleteLocalRef(env, jpath);
                    failed = 1;
                    break;
                }

                const AVCodec *dec = avcodec_find_decoder(in_ctx->streams[a_idx]->codecpar->codec_id);
                AVCodecContext *dec_ctx = dec ? avcodec_alloc_context3(dec) : NULL;
                if (!dec_ctx || avcodec_parameters_to_context(dec_ctx, in_ctx->streams[a_idx]->codecpar) < 0 ||
                    avcodec_open2(dec_ctx, dec, NULL) < 0) {
                    if (dec_ctx) avcodec_free_context(&dec_ctx);
                    avformat_close_input(&in_ctx);
                    (*env)->ReleaseStringUTFChars(env, jpath, in_path);
                    (*env)->DeleteLocalRef(env, jpath);
                    failed = 1;
                    break;
                }

                int dec_sr = dec_ctx->sample_rate > 0 ? dec_ctx->sample_rate : 44100;
                SwrContext *swr = NULL;
                AVChannelLayout in_ch = {0};
                if (dec_ctx->ch_layout.nb_channels > 0) av_channel_layout_copy(&in_ch, &dec_ctx->ch_layout);
                else av_channel_layout_default(&in_ch, 2);

                if (swr_alloc_set_opts2(&swr, &enc_ctx->ch_layout, enc_ctx->sample_fmt, enc_ctx->sample_rate,
                                        &in_ch, dec_ctx->sample_fmt, dec_sr, 0, NULL) >= 0 &&
                    swr_init(swr) >= 0) {
                    AVPacket *pkt = av_packet_alloc();
                    AVFrame *in_f = av_frame_alloc();
                    if (!pkt || !in_f) {
                        failed = 1;
                    } else {
                        while (av_read_frame(in_ctx, pkt) >= 0) {
                            if (native_bridge_is_cancelled(&bridge)) { cancelled = 1; av_packet_unref(pkt); break; }
                            if (pkt->stream_index == a_idx && avcodec_send_packet(dec_ctx, pkt) >= 0) {
                                while (avcodec_receive_frame(dec_ctx, in_f) >= 0) {
                                    int est = swr_get_out_samples(swr, in_f->nb_samples);
                                    int max_out = est >= 0 ? est + 64 : 0;
                                    uint8_t **conv = NULL;
                                    if (max_out > 0 && av_samples_alloc_array_and_samples(&conv, NULL, 2, max_out, enc_ctx->sample_fmt, 0) >= 0) {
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
                                            encode_audio_frame_to_out(enc_ctx, out_ctx, out_st, out_f, out_pkt, &written_packets);
                                        }
                                        av_frame_unref(out_f);
                                    }
                                    av_frame_unref(in_f);
                                }
                            }
                            av_packet_unref(pkt);
                        }
                        if (!cancelled) {
                            // Flush decoder & swr for this track
                            avcodec_send_packet(dec_ctx, NULL);
                            while (avcodec_receive_frame(dec_ctx, in_f) >= 0) {
                                int est = swr_get_out_samples(swr, in_f->nb_samples);
                                int max_out = est >= 0 ? est + 64 : 0;
                                uint8_t **conv = NULL;
                                if (max_out > 0 && av_samples_alloc_array_and_samples(&conv, NULL, 2, max_out, enc_ctx->sample_fmt, 0) >= 0) {
                                    int n = swr_convert(swr, conv, max_out, (const uint8_t **)in_f->extended_data, in_f->nb_samples);
                                    if (n > 0) av_audio_fifo_write(fifo, (void **)conv, n);
                                    av_freep(&conv[0]); av_freep(&conv);
                                }
                                av_frame_unref(in_f);
                            }
                            int rem = swr_get_out_samples(swr, 0);
                            if (rem > 0) {
                                uint8_t **conv = NULL;
                                if (av_samples_alloc_array_and_samples(&conv, NULL, 2, rem + 64, enc_ctx->sample_fmt, 0) >= 0) {
                                    int n = swr_convert(swr, conv, rem + 64, NULL, 0);
                                    if (n > 0) av_audio_fifo_write(fifo, (void **)conv, n);
                                    av_freep(&conv[0]); av_freep(&conv);
                                }
                            }
                            while (av_audio_fifo_size(fifo) >= frame_size) {
                                out_f->nb_samples = frame_size;
                                av_channel_layout_copy(&out_f->ch_layout, &enc_ctx->ch_layout);
                                out_f->format = enc_ctx->sample_fmt;
                                out_f->sample_rate = enc_ctx->sample_rate;
                                if (av_frame_get_buffer(out_f, 0) >= 0) {
                                    av_audio_fifo_read(fifo, (void **)out_f->data, frame_size);
                                    out_f->pts = next_pts; next_pts += frame_size;
                                    encode_audio_frame_to_out(enc_ctx, out_ctx, out_st, out_f, out_pkt, &written_packets);
                                }
                                av_frame_unref(out_f);
                            }
                        }
                    }
                    av_frame_free(&in_f);
                    av_packet_free(&pkt);
                } else {
                    failed = 1;
                }
                if (swr) swr_free(&swr);
                av_channel_layout_uninit(&in_ch);
                avcodec_free_context(&dec_ctx);
                avformat_close_input(&in_ctx);
                (*env)->ReleaseStringUTFChars(env, jpath, in_path);
                (*env)->DeleteLocalRef(env, jpath);
                native_bridge_report_progress(&bridge, ((i + 1) * 100) / count);
            }

            if (!cancelled && !failed) {
                drain_audio_fifo_to_encoder(fifo, enc_ctx, out_ctx, out_st, out_f, out_pkt,
                                            frame_size, &next_pts, &written_packets);
                encode_audio_frame_to_out(enc_ctx, out_ctx, out_st, NULL, out_pkt, &written_packets);
                if (written_packets > 0) {
                    av_write_trailer(out_ctx);
                    ok = JNI_TRUE;
                }
            }
            av_frame_free(&out_f);
            av_packet_free(&out_pkt);
            if (fifo) av_audio_fifo_free(fifo);
        }
        if (out_ctx->pb) avio_closep(&out_ctx->pb);
        avformat_free_context(out_ctx);
    }
    if (enc_ctx) avcodec_free_context(&enc_ctx);
    (*env)->ReleaseStringUTFChars(env, output_path, out_path);
    return ok;
}

/* ── 6. Filter Audio via libavfilter (Remove Silence, Speed & Pitch) ────── */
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

    int first_sr = 44100;
    enum AVSampleFormat first_fmt = AV_SAMPLE_FMT_FLTP;
    AVChannelLayout first_ch = {0};

    if (dec_ctx && avcodec_parameters_to_context(dec_ctx, in_st->codecpar) >= 0 &&
        avcodec_open2(dec_ctx, dec, NULL) >= 0 &&
        probe_first_audio_frame(in_ctx, a_idx, dec_ctx, &first_sr, &first_fmt, &first_ch)) {

        AVFilterGraph *graph = avfilter_graph_alloc();
        AVFilterContext *src_ctx = NULL, *sink_ctx = NULL;
        char ch_desc[64] = "stereo";
        if (first_ch.nb_channels > 0) {
            av_channel_layout_describe(&first_ch, ch_desc, sizeof(ch_desc));
        }
        const char *fmt_name = av_get_sample_fmt_name(first_fmt);
        if (!fmt_name) fmt_name = "fltp";
        char args[256];
        snprintf(args, sizeof(args),
                 "time_base=1/%d:sample_rate=%d:sample_fmt=%s:channel_layout=%s",
                 first_sr, first_sr, fmt_name, ch_desc);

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
                        write_header_faststart(out_ctx) >= 0) {

                        int frame_size = enc_ctx->frame_size > 0 ? enc_ctx->frame_size : 1024;
                        AVAudioFifo *fifo = av_audio_fifo_alloc(enc_ctx->sample_fmt, 2, frame_size * 4);
                        SwrContext *swr = NULL;
                        AVPacket *pkt = av_packet_alloc();
                        AVPacket *out_pkt = av_packet_alloc();
                        AVFrame *dec_f = av_frame_alloc();
                        AVFrame *filt_f = av_frame_alloc();
                        AVFrame *out_f = av_frame_alloc();
                        int64_t total_us = in_ctx->duration > 0 ? in_ctx->duration : 0;
                        int64_t next_pts = 0;
                        int64_t written_packets = 0;
                        int cancelled = (!fifo || !pkt || !out_pkt || !dec_f || !filt_f || !out_f) ? 1 : 0;

                        while (!cancelled && av_read_frame(in_ctx, pkt) >= 0) {
                            if (native_bridge_is_cancelled(&bridge)) { cancelled = 1; av_packet_unref(pkt); break; }
                            if (pkt->stream_index == a_idx) {
                                if (total_us > 0 && pkt->pts != AV_NOPTS_VALUE) {
                                    int64_t cur_us = av_rescale_q(pkt->pts, in_st->time_base, AV_TIME_BASE_Q);
                                    native_bridge_report_progress(&bridge, (int)((cur_us * 100) / total_us));
                                }
                                if (avcodec_send_packet(dec_ctx, pkt) >= 0) {
                                    while (avcodec_receive_frame(dec_ctx, dec_f) >= 0) {
                                        if (av_buffersrc_add_frame_flags(src_ctx, dec_f, AV_BUFFERSRC_FLAG_KEEP_REF) >= 0) {
                                            while (av_buffersink_get_frame(sink_ctx, filt_f) >= 0) {
                                                if (!swr) {
                                                    int f_sr = filt_f->sample_rate > 0 ? filt_f->sample_rate : 44100;
                                                    if (swr_alloc_set_opts2(&swr, &enc_ctx->ch_layout, enc_ctx->sample_fmt, enc_ctx->sample_rate,
                                                                            &filt_f->ch_layout, filt_f->format, f_sr, 0, NULL) < 0 ||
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
                                                        encode_audio_frame_to_out(enc_ctx, out_ctx, out_st, out_f, out_pkt, &written_packets);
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
                            // Flush decoder -> send EOF to filtergraph -> drain sink -> flush swr -> drain FIFO -> flush encoder
                            avcodec_send_packet(dec_ctx, NULL);
                            while (avcodec_receive_frame(dec_ctx, dec_f) >= 0) {
                                av_buffersrc_add_frame_flags(src_ctx, dec_f, AV_BUFFERSRC_FLAG_KEEP_REF);
                                av_frame_unref(dec_f);
                            }
                            av_buffersrc_add_frame_flags(src_ctx, NULL, 0);
                            while (av_buffersink_get_frame(sink_ctx, filt_f) >= 0) {
                                if (!swr) {
                                    int f_sr = filt_f->sample_rate > 0 ? filt_f->sample_rate : 44100;
                                    if (swr_alloc_set_opts2(&swr, &enc_ctx->ch_layout, enc_ctx->sample_fmt, enc_ctx->sample_rate,
                                                            &filt_f->ch_layout, filt_f->format, f_sr, 0, NULL) < 0 ||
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
                                av_frame_unref(filt_f);
                            }
                            if (swr) {
                                int rem = swr_get_out_samples(swr, 0);
                                if (rem > 0) {
                                    uint8_t **conv = NULL;
                                    if (av_samples_alloc_array_and_samples(&conv, NULL, 2, rem + 64, enc_ctx->sample_fmt, 0) >= 0) {
                                        int n = swr_convert(swr, conv, rem + 64, NULL, 0);
                                        if (n > 0) av_audio_fifo_write(fifo, (void **)conv, n);
                                        av_freep(&conv[0]); av_freep(&conv);
                                    }
                                }
                            }
                            drain_audio_fifo_to_encoder(fifo, enc_ctx, out_ctx, out_st, out_f, out_pkt,
                                                        frame_size, &next_pts, &written_packets);
                            encode_audio_frame_to_out(enc_ctx, out_ctx, out_st, NULL, out_pkt, &written_packets);
                            if (written_packets > 0) {
                                av_write_trailer(out_ctx);
                                native_bridge_report_progress(&bridge, 100);
                                ok = JNI_TRUE;
                            }
                        }
                        if (swr) swr_free(&swr);
                        av_frame_free(&out_f);
                        av_frame_free(&filt_f);
                        av_frame_free(&dec_f);
                        av_packet_free(&out_pkt);
                        av_packet_free(&pkt);
                        if (fifo) av_audio_fifo_free(fifo);
                    }
                    if (out_ctx->pb) avio_closep(&out_ctx->pb);
                    avformat_free_context(out_ctx);
                }
                if (enc_ctx) avcodec_free_context(&enc_ctx);
            }
        }
        avfilter_inout_free(&inputs);
        avfilter_inout_free(&outputs);
        avfilter_graph_free(&graph);
    }

    av_channel_layout_uninit(&first_ch);
    if (dec_ctx) avcodec_free_context(&dec_ctx);
    avformat_close_input(&in_ctx);
    (*env)->ReleaseStringUTFChars(env, media_path, in_path);
    (*env)->ReleaseStringUTFChars(env, output_path, out_path);
    (*env)->ReleaseStringUTFChars(env, afilter_str, afilter);
    return ok;
}

/* ── 7. Offline Neural Voice Cleaner via bundled RNNoise (48 kHz) ───────── */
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
            write_header_faststart(out_ctx) >= 0) {

            int in_sr = dec_ctx->sample_rate > 0 ? dec_ctx->sample_rate : 48000;
            SwrContext *swr = NULL;
            AVChannelLayout in_ch = {0};
            if (dec_ctx->ch_layout.nb_channels > 0) av_channel_layout_copy(&in_ch, &dec_ctx->ch_layout);
            else av_channel_layout_default(&in_ch, 1);
            AVChannelLayout mono = AV_CHANNEL_LAYOUT_MONO;

            if (swr_alloc_set_opts2(&swr, &mono, AV_SAMPLE_FMT_FLT, 48000,
                                    &in_ch, dec_ctx->sample_fmt, in_sr, 0, NULL) >= 0 &&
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
                float rnn_in[480], rnn_out[480], prev_in[480], blended[480];
                memset(prev_in, 0, sizeof(prev_in));
                int64_t total_us = in_ctx->duration > 0 ? in_ctx->duration : 0;
                int64_t next_pts = 0;
                int64_t written_packets = 0;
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
                                    for (int k = 0; k < rnn_n; k++) rnn_in[k] *= 32768.0f;
                                    rnnoise_process_frame(st, rnn_out, rnn_in);
                                    // Delay-compensated dry/wet blend eliminates 10ms comb-filter echo
                                    for (int k = 0; k < rnn_n; k++) {
                                        float s = ((rnn_out[k] * wet) + (prev_in[k] * dry)) / 32768.0f;
                                        if (s > 1.0f) s = 1.0f;
                                        else if (s < -1.0f) s = -1.0f;
                                        blended[k] = s;
                                    }
                                    memcpy(prev_in, rnn_in, sizeof(prev_in));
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
                                            encode_audio_frame_to_out(enc_ctx, out_ctx, out_st, out_f, out_pkt, &written_packets);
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
                    // Flush decoder
                    avcodec_send_packet(dec_ctx, NULL);
                    while (avcodec_receive_frame(dec_ctx, dec_f) >= 0) {
                        int est = swr_get_out_samples(swr, dec_f->nb_samples);
                        int max_out = est >= 0 ? est + 64 : 0;
                        float *pcm = max_out > 0 ? (float *)malloc((size_t)max_out * sizeof(float)) : NULL;
                        if (pcm) {
                            uint8_t *planes[1] = { (uint8_t *)pcm };
                            int n = swr_convert(swr, planes, max_out, (const uint8_t **)dec_f->extended_data, dec_f->nb_samples);
                            if (n > 0) { void *ptrs[1] = { pcm }; av_audio_fifo_write(in_fifo, ptrs, n); }
                            free(pcm);
                        }
                        av_frame_unref(dec_f);
                    }
                    // Flush swr
                    int swr_rem = swr_get_out_samples(swr, 0);
                    if (swr_rem > 0) {
                        int max_out = swr_rem + 64;
                        float *pcm = (float *)malloc((size_t)max_out * sizeof(float));
                        if (pcm) {
                            uint8_t *planes[1] = { (uint8_t *)pcm };
                            int n = swr_convert(swr, planes, max_out, NULL, 0);
                            if (n > 0) { void *ptrs[1] = { pcm }; av_audio_fifo_write(in_fifo, ptrs, n); }
                            free(pcm);
                        }
                    }
                    // Process all full 480-sample frames remaining in in_fifo
                    while (av_audio_fifo_size(in_fifo) >= rnn_n) {
                        void *r_ptrs[1] = { rnn_in };
                        av_audio_fifo_read(in_fifo, r_ptrs, rnn_n);
                        for (int k = 0; k < rnn_n; k++) rnn_in[k] *= 32768.0f;
                        rnnoise_process_frame(st, rnn_out, rnn_in);
                        for (int k = 0; k < rnn_n; k++) {
                            float s = ((rnn_out[k] * wet) + (prev_in[k] * dry)) / 32768.0f;
                            if (s > 1.0f) s = 1.0f; else if (s < -1.0f) s = -1.0f;
                            blended[k] = s;
                        }
                        memcpy(prev_in, rnn_in, sizeof(prev_in));
                        void *w_ptrs[1] = { blended };
                        av_audio_fifo_write(out_fifo, w_ptrs, rnn_n);
                    }
                    // Zero-pad and process remaining < 480 samples
                    int rem_in = av_audio_fifo_size(in_fifo);
                    if (rem_in > 0) {
                        memset(rnn_in, 0, sizeof(rnn_in));
                        void *r_ptrs[1] = { rnn_in };
                        av_audio_fifo_read(in_fifo, r_ptrs, rem_in);
                        for (int k = 0; k < rem_in; k++) rnn_in[k] *= 32768.0f;
                        rnnoise_process_frame(st, rnn_out, rnn_in);
                        for (int k = 0; k < rnn_n; k++) {
                            float s = ((rnn_out[k] * wet) + (prev_in[k] * dry)) / 32768.0f;
                            if (s > 1.0f) s = 1.0f; else if (s < -1.0f) s = -1.0f;
                            blended[k] = s;
                        }
                        memcpy(prev_in, rnn_in, sizeof(prev_in));
                        void *w_ptrs[1] = { blended };
                        av_audio_fifo_write(out_fifo, w_ptrs, rnn_n);
                    }
                    // 1 zero-padded synthesis tail frame to flush RNNoise's 10ms lookahead
                    memset(rnn_in, 0, sizeof(rnn_in));
                    rnnoise_process_frame(st, rnn_out, rnn_in);
                    for (int k = 0; k < rnn_n; k++) {
                        float s = ((rnn_out[k] * wet) + (prev_in[k] * dry)) / 32768.0f;
                        if (s > 1.0f) s = 1.0f; else if (s < -1.0f) s = -1.0f;
                        blended[k] = s;
                    }
                    void *w_tail[1] = { blended };
                    av_audio_fifo_write(out_fifo, w_tail, rnn_n);

                    // Drain all remaining samples in out_fifo and flush encoder
                    drain_audio_fifo_to_encoder(out_fifo, enc_ctx, out_ctx, out_st, out_f, out_pkt,
                                                enc_n, &next_pts, &written_packets);
                    encode_audio_frame_to_out(enc_ctx, out_ctx, out_st, NULL, out_pkt, &written_packets);
                    if (written_packets > 0) {
                        av_write_trailer(out_ctx);
                        native_bridge_report_progress(&bridge, 100);
                        ok = JNI_TRUE;
                    }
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
