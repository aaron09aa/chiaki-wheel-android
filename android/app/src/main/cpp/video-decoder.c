// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

#include "video-decoder.h"

#include <jni.h>

#include <media/NdkMediaCodec.h>
#include <media/NdkMediaFormat.h>
#include <android/native_window_jni.h>

#include <string.h>
#include <time.h>

#define INPUT_BUFFER_TIMEOUT_MS 10

static void *android_chiaki_video_decoder_output_thread_func(void *user);

static uint64_t monotonic_us(void)
{
	struct timespec ts;
	clock_gettime(CLOCK_MONOTONIC, &ts);
	return (uint64_t)ts.tv_sec * 1000000ULL + (uint64_t)(ts.tv_nsec / 1000L);
}

ChiakiErrorCode android_chiaki_video_decoder_init(AndroidChiakiVideoDecoder *decoder, ChiakiLog *log, int32_t target_width, int32_t target_height, ChiakiCodec codec, bool low_latency)
{
	decoder->log = log;
	decoder->codec = NULL;
	decoder->window = NULL;
	decoder->timestamp_cur = 0;
	decoder->target_width = target_width;
	decoder->target_height = target_height;
	decoder->target_codec = codec;
	decoder->shutdown_output = false;
	decoder->low_latency_enabled = low_latency;
	memset(decoder->queue_time_us, 0, sizeof(decoder->queue_time_us));
	atomic_init(&decoder->stats_fps, 0);
	atomic_init(&decoder->stats_decode_us, 0);
	atomic_init(&decoder->stats_frames_lost, 0);
	return chiaki_mutex_init(&decoder->codec_mutex, false);
}

static void kill_decoder(AndroidChiakiVideoDecoder *decoder)
{
	chiaki_mutex_lock(&decoder->codec_mutex);
	decoder->shutdown_output = true;
	ssize_t codec_buf_index = AMediaCodec_dequeueInputBuffer(decoder->codec, 1000);
	if(codec_buf_index >= 0)
	{
		CHIAKI_LOGI(decoder->log, "Video Decoder sending EOS buffer");
		AMediaCodec_queueInputBuffer(decoder->codec, (size_t)codec_buf_index, 0, 0, decoder->timestamp_cur++, AMEDIACODEC_BUFFER_FLAG_END_OF_STREAM);
		AMediaCodec_stop(decoder->codec);
		chiaki_mutex_unlock(&decoder->codec_mutex);
		chiaki_thread_join(&decoder->output_thread, NULL);
	}
	else
	{
		CHIAKI_LOGE(decoder->log, "Failed to get input buffer for shutting down Video Decoder!");
		AMediaCodec_stop(decoder->codec);
		chiaki_mutex_unlock(&decoder->codec_mutex);
	}
	AMediaCodec_delete(decoder->codec);
	decoder->codec = NULL;
	decoder->shutdown_output = false;
}

void android_chiaki_video_decoder_fini(AndroidChiakiVideoDecoder *decoder)
{
	if(decoder->codec)
		kill_decoder(decoder);
	if(decoder->window)
	{
		ANativeWindow_release(decoder->window);
		decoder->window = NULL;
	}
	chiaki_mutex_fini(&decoder->codec_mutex);
}

static AMediaFormat *create_video_format(const char *mime, int32_t width, int32_t height, bool low_latency)
{
	AMediaFormat *format = AMediaFormat_new();
	AMediaFormat_setString(format, AMEDIAFORMAT_KEY_MIME, mime);
	AMediaFormat_setInt32(format, AMEDIAFORMAT_KEY_WIDTH, width);
	AMediaFormat_setInt32(format, AMEDIAFORMAT_KEY_HEIGHT, height);

	if(low_latency)
	{
		// Android 11+ (API 30) official zero-reorder-buffer hardware low-latency flag
		AMediaFormat_setInt32(format, "low-latency", 1);
		// Realtime thread/DSP priority (0 = realtime)
		AMediaFormat_setInt32(format, "priority", 0);
		// Max operating rate to avoid DVFS downclocking delay on burst frames
		AMediaFormat_setInt32(format, "operating-rate", 240);
		// Vendor low-latency decoder extensions (Snapdragon QTI, HiSilicon, Exynos/RTC, MediaTek)
		AMediaFormat_setInt32(format, "vendor.qti-ext-dec-low-latency.enable", 1);
		AMediaFormat_setInt32(format, "vendor.qti-ext-dec-picture-order.enable", 1);
		AMediaFormat_setInt32(format, "vendor.hisi-ext-low-latency-video-dec.video-scene-for-low-latency-req", 1);
		AMediaFormat_setInt32(format, "vendor.hisi-ext-low-latency-video-dec.video-scene-for-low-latency-rdy", -1);
		AMediaFormat_setInt32(format, "vendor.rtc-ext-dec-low-latency.enable", 1);
		AMediaFormat_setInt32(format, "vendor.low-latency.enable", 1);
		AMediaFormat_setInt32(format, "vdec-lowlatency", 1);
	}
	return format;
}

void android_chiaki_video_decoder_set_surface(AndroidChiakiVideoDecoder *decoder, JNIEnv *env, jobject surface)
{
	chiaki_mutex_lock(&decoder->codec_mutex);

	if(!surface)
	{
		if(decoder->codec)
		{
			chiaki_mutex_unlock(&decoder->codec_mutex);
			kill_decoder(decoder);
			chiaki_mutex_lock(&decoder->codec_mutex);
			CHIAKI_LOGI(decoder->log, "Decoder shut down after surface was removed");
		}
		chiaki_mutex_unlock(&decoder->codec_mutex);
		return;
	}

	if(decoder->codec)
	{
#if __ANDROID_API__ >= 23
		CHIAKI_LOGI(decoder->log, "Video decoder already initialized, swapping surface");
		ANativeWindow *new_window = ANativeWindow_fromSurface(env, surface);
		AMediaCodec_setOutputSurface(decoder->codec, new_window);
		if(decoder->window)
			ANativeWindow_release(decoder->window);
		decoder->window = new_window;
#else
		CHIAKI_LOGE(decoder->log, "Video Decoder already initialized");
#endif
		goto beach;
	}

	decoder->window = ANativeWindow_fromSurface(env, surface);

	const char *mime = chiaki_codec_is_h265(decoder->target_codec) ? "video/hevc" : "video/avc";
	CHIAKI_LOGI(decoder->log, "Initializing decoder with mime %s (low_latency=%d)", mime, (int)decoder->low_latency_enabled);

	decoder->codec = AMediaCodec_createDecoderByType(mime);
	if(!decoder->codec)
	{
		CHIAKI_LOGE(decoder->log, "Failed to create AMediaCodec for mime type %s", mime);
		goto error_surface;
	}

	AMediaFormat *format = create_video_format(mime, decoder->target_width, decoder->target_height, decoder->low_latency_enabled);
	media_status_t r = AMediaCodec_configure(decoder->codec, format, decoder->window, NULL, 0);
	AMediaFormat_delete(format);

	if(r != AMEDIA_OK && decoder->low_latency_enabled)
	{
		CHIAKI_LOGW(decoder->log, "Low-latency AMediaCodec_configure() returned %d, falling back to baseline format", (int)r);
		AMediaCodec_delete(decoder->codec);
		decoder->codec = AMediaCodec_createDecoderByType(mime);
		if(!decoder->codec)
			goto error_surface;
		AMediaFormat *fallback = create_video_format(mime, decoder->target_width, decoder->target_height, false);
		r = AMediaCodec_configure(decoder->codec, fallback, decoder->window, NULL, 0);
		AMediaFormat_delete(fallback);
	}

	if(r != AMEDIA_OK)
	{
		CHIAKI_LOGE(decoder->log, "AMediaCodec_configure() failed: %d", (int)r);
		goto error_codec;
	}

	r = AMediaCodec_start(decoder->codec);
	if(r != AMEDIA_OK)
	{
		CHIAKI_LOGE(decoder->log, "AMediaCodec_start() failed: %d", (int)r);
		goto error_codec;
	}

	ChiakiErrorCode err = chiaki_thread_create(&decoder->output_thread, android_chiaki_video_decoder_output_thread_func, decoder);
	if(err != CHIAKI_ERR_SUCCESS)
	{
		CHIAKI_LOGE(decoder->log, "Failed to create output thread for AMediaCodec");
		goto error_codec;
	}

	goto beach;

error_codec:
	AMediaCodec_delete(decoder->codec);
	decoder->codec = NULL;

error_surface:
	if(decoder->window)
	{
		ANativeWindow_release(decoder->window);
		decoder->window = NULL;
	}

beach:
	chiaki_mutex_unlock(&decoder->codec_mutex);
}

bool android_chiaki_video_decoder_video_sample(uint8_t *buf, size_t buf_size, int32_t frames_lost, bool frame_recovered, void *user)
{
	(void)frame_recovered;
	bool r = true;
	AndroidChiakiVideoDecoder *decoder = user;
	if(frames_lost > 0)
		atomic_fetch_add_explicit(&decoder->stats_frames_lost, (uint32_t)frames_lost, memory_order_relaxed);

	chiaki_mutex_lock(&decoder->codec_mutex);

	if(!decoder->codec)
	{
		CHIAKI_LOGE(decoder->log, "Received video data, but decoder is not initialized!");
		goto beach;
	}

	while(buf_size > 0)
	{
		ssize_t codec_buf_index = AMediaCodec_dequeueInputBuffer(decoder->codec, INPUT_BUFFER_TIMEOUT_MS * 1000);
		if(codec_buf_index < 0)
		{
			CHIAKI_LOGE(decoder->log, "Failed to get input buffer");
			r = false;
			goto beach;
		}

		size_t codec_buf_size;
		uint8_t *codec_buf = AMediaCodec_getInputBuffer(decoder->codec, (size_t)codec_buf_index, &codec_buf_size);
		size_t codec_sample_size = buf_size;
		if(codec_sample_size > codec_buf_size)
			codec_sample_size = codec_buf_size;

		memcpy(codec_buf, buf, codec_sample_size);
		uint64_t pts = decoder->timestamp_cur++;
		decoder->queue_time_us[pts & (CHIAKI_DECODER_TS_RING_SIZE - 1)] = monotonic_us();

		media_status_t status = AMediaCodec_queueInputBuffer(decoder->codec, (size_t)codec_buf_index, 0, codec_sample_size, pts, 0);
		if(status != AMEDIA_OK)
			CHIAKI_LOGE(decoder->log, "AMediaCodec_queueInputBuffer() failed: %d", (int)status);

		buf += codec_sample_size;
		buf_size -= codec_sample_size;
	}

beach:
	chiaki_mutex_unlock(&decoder->codec_mutex);
	return r;
}

static void *android_chiaki_video_decoder_output_thread_func(void *user)
{
	AndroidChiakiVideoDecoder *decoder = user;
	uint64_t fps_window_start_us = monotonic_us();
	uint32_t frames_in_window = 0;
	uint32_t smoothed_decode_us = 0;

	while(1)
	{
		AMediaCodecBufferInfo info;
		ssize_t status = AMediaCodec_dequeueOutputBuffer(decoder->codec, &info, 250000);
		if(status >= 0)
		{
			uint64_t now_us = monotonic_us();
			uint64_t pts = (uint64_t)info.presentationTimeUs;
			uint64_t queued_us = decoder->queue_time_us[pts & (CHIAKI_DECODER_TS_RING_SIZE - 1)];
			if(queued_us > 0 && now_us >= queued_us)
			{
				uint32_t sample_us = (uint32_t)(now_us - queued_us);
				if(sample_us < 500000U)
				{
					smoothed_decode_us = smoothed_decode_us == 0
						? sample_us
						: (smoothed_decode_us * 3U + sample_us) / 4U;
					atomic_store_explicit(&decoder->stats_decode_us, smoothed_decode_us, memory_order_relaxed);
				}
			}

			AMediaCodec_releaseOutputBuffer(decoder->codec, (size_t)status, info.size != 0);

			if(info.size != 0)
			{
				frames_in_window++;
				uint64_t elapsed_us = now_us - fps_window_start_us;
				if(elapsed_us >= 500000ULL)
				{
					uint32_t fps = (uint32_t)((frames_in_window * 1000000ULL + elapsed_us / 2ULL) / elapsed_us);
					atomic_store_explicit(&decoder->stats_fps, fps, memory_order_relaxed);
					frames_in_window = 0;
					fps_window_start_us = now_us;
				}
			}

			if(info.flags & AMEDIACODEC_BUFFER_FLAG_END_OF_STREAM)
			{
				CHIAKI_LOGI(decoder->log, "AMediaCodec reported EOS");
				break;
			}
		}
		else if(status != AMEDIACODEC_INFO_TRY_AGAIN_LATER &&
				status != AMEDIACODEC_INFO_OUTPUT_FORMAT_CHANGED &&
				status != AMEDIACODEC_INFO_OUTPUT_BUFFERS_CHANGED)
		{
			chiaki_mutex_lock(&decoder->codec_mutex);
			bool shutdown = decoder->shutdown_output;
			chiaki_mutex_unlock(&decoder->codec_mutex);
			if(shutdown)
			{
				CHIAKI_LOGI(decoder->log, "Video Decoder Output Thread detected shutdown after reported error");
				break;
			}
		}
		else
		{
			chiaki_mutex_lock(&decoder->codec_mutex);
			bool shutdown = decoder->shutdown_output;
			chiaki_mutex_unlock(&decoder->codec_mutex);
			if(shutdown)
				break;
		}
	}

	CHIAKI_LOGI(decoder->log, "Video Decoder Output Thread exiting");
	return NULL;
}

uint64_t android_chiaki_video_decoder_get_stats_packed(AndroidChiakiVideoDecoder *decoder)
{
	uint32_t fps = atomic_load_explicit(&decoder->stats_fps, memory_order_relaxed);
	uint32_t dec_us = atomic_load_explicit(&decoder->stats_decode_us, memory_order_relaxed);
	return ((uint64_t)fps << 32) | (uint64_t)dec_us;
}
