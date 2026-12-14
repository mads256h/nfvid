// On-device decode benchmark for the FFmpeg software video path (see
// PERFORMANCE.md). Uses the same libavcodec / libswscale as the app, and
// nextlib's SplitDecoder (split=N).
//
//   vc1bench <file> <max frames> [option=value ...]
//
// Options starting with "sws=" select the output conversion that the app's
// renderer does per frame: sws=none (decode only, default), sws=rgba (what
// nextlib's ffmpegRenderFrame does: same-size bilinear YUV420P -> RGBA).
// ts=app|dts: block timestamps as pts (nextlib before F1) or dts; print=N
// prints the first N output timestamps; hash=1 prints a hash of all decoded
// pixels; split=N decodes with N SplitDecoder instances. Every other
// option=value is passed to avcodec_open2 (e.g. skip_loop_filter=all).
extern "C" {
#include <libavcodec/avcodec.h>
#include <libavformat/avformat.h>
#include <libavutil/imgutils.h>
#include <libswscale/swscale.h>
}
#include "split_decoder.h"
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

static double now(clockid_t clock) {
    struct timespec ts;
    clock_gettime(clock, &ts);
    return ts.tv_sec + ts.tv_nsec / 1e9;
}

static int compare(const void *a, const void *b) {
    double x = *(const double *)a, y = *(const double *)b;
    return x < y ? -1 : x > y;
}

int main(int argc, char **argv) {
    if (argc < 3) {
        fprintf(stderr, "usage: %s <file> <max frames> [sws=none|rgba] [opt=value ...]\n", argv[0]);
        return 2;
    }
    const int max_frames = atoi(argv[2]);
    const char *sws_mode = "none";
    // ts=app: block timestamp as pts (what nextlib does); ts=dts: as dts only.
    const char *ts_mode = "app";
    int print = 0;
    // hash=1: FNV-1a over all decoded pixels, to check optimizations are exact.
    int hash = 0;
    int split = 0;
    uint64_t fnv = 0xcbf29ce484222325ULL;
    AVDictionary *options = NULL;
    for (int i = 3; i < argc; i++) {
        char *eq = strchr(argv[i], '=');
        if (!eq) continue;
        *eq = 0;
        if (!strcmp(argv[i], "sws")) sws_mode = eq + 1;
        else if (!strcmp(argv[i], "ts")) ts_mode = eq + 1;
        else if (!strcmp(argv[i], "print")) print = atoi(eq + 1);
        else if (!strcmp(argv[i], "hash")) hash = atoi(eq + 1);
        else if (!strcmp(argv[i], "split")) split = atoi(eq + 1);
        else av_dict_set(&options, argv[i], eq + 1, 0);
    }

    AVFormatContext *format = NULL;
    if (avformat_open_input(&format, argv[1], NULL, NULL) < 0 ||
        avformat_find_stream_info(format, NULL) < 0) {
        fprintf(stderr, "cannot open %s\n", argv[1]);
        return 1;
    }
    const int stream = av_find_best_stream(format, AVMEDIA_TYPE_VIDEO, -1, -1, NULL, 0);
    const AVCodec *codec = avcodec_find_decoder(format->streams[stream]->codecpar->codec_id);
    if (!av_dict_get(options, "threads", NULL, 0)) av_dict_set(&options, "threads", "4", 0);
    auto open_context = [&]() -> AVCodecContext * {
        AVCodecContext *context = avcodec_alloc_context3(codec);
        avcodec_parameters_to_context(context, format->streams[stream]->codecpar);
        AVDictionary *copy = NULL;
        av_dict_copy(&copy, options, 0);
        if (avcodec_open2(context, codec, &copy) < 0) {
            fprintf(stderr, "cannot open decoder\n");
            exit(1);
        }
        const AVDictionaryEntry *unused = NULL;
        while ((unused = av_dict_iterate(copy, unused)))
            fprintf(stderr, "warning: unused option %s\n", unused->key);
        av_dict_free(&copy);
        return context;
    };
    AVCodecContext *context = open_context();
    std::unique_ptr<SplitDecoder> splitter;
    if (split > 1) {
        std::vector<AVCodecContext *> contexts{context};
        for (int i = 1; i < split; i++) contexts.push_back(open_context());
        splitter = std::make_unique<SplitDecoder>(contexts);
    }

    // Read all packets first, so file I/O and demuxing are not timed.
    AVPacket **packets = (AVPacket **)calloc(max_frames + 64, sizeof(*packets));
    int count = 0;
    AVPacket *packet = av_packet_alloc();
    while (count < max_frames && av_read_frame(format, packet) >= 0) {
        if (packet->stream_index == stream) {
            // Media3's MatroskaExtractor hands over the block timestamp, which
            // libavformat reports as dts for V_MS/VFW/FOURCC tracks.
            AVPacket *copy = av_packet_clone(packet);
            const int64_t block_time = packet->dts != AV_NOPTS_VALUE ? packet->dts : packet->pts;
            copy->pts = !strcmp(ts_mode, "dts") ? AV_NOPTS_VALUE : block_time;
            copy->dts = !strcmp(ts_mode, "dts") ? block_time : AV_NOPTS_VALUE;
            packets[count++] = copy;
        }
        av_packet_unref(packet);
    }

    AVFrame *frame = av_frame_alloc();
    struct SwsContext *sws = NULL;
    uint8_t *rgba = NULL;
    int rgba_stride = 0;
    double *decode_times = (double *)calloc(count + 64, sizeof(double));
    double *sws_times = (double *)calloc(count + 64, sizeof(double));
    int frames = 0;
    double decode_total = 0, sws_total = 0;
    const double wall_start = now(CLOCK_MONOTONIC), cpu_start = now(CLOCK_PROCESS_CPUTIME_ID);
    for (int i = 0; i <= count; i++) {
        double start = now(CLOCK_MONOTONIC);
        if (splitter) splitter->Send(i < count ? packets[i] : NULL);
        else avcodec_send_packet(context, i < count ? packets[i] : NULL);
        for (;;) {
            int result;
            if (splitter) {
                AVFrame *out;
                result = splitter->Receive(&out);
                if (!result) {
                    av_frame_move_ref(frame, out);
                    av_frame_free(&out);
                }
            } else {
                result = avcodec_receive_frame(context, frame);
            }
            double decoded = now(CLOCK_MONOTONIC);
            decode_total += decoded - start;
            if (result < 0) break;
            decode_times[frames] = decoded - start;
            if (frames < print)
                printf("%c pts=%lld best_effort=%lld\n", av_get_picture_type_char(frame->pict_type),
                       (long long)frame->pts, (long long)frame->best_effort_timestamp);
            if (!strcmp(sws_mode, "rgba")) {
                if (!sws) {
                    sws = sws_getContext(frame->width, frame->height, (AVPixelFormat)frame->format,
                            frame->width, frame->height, AV_PIX_FMT_RGBA, SWS_BILINEAR, NULL, NULL, NULL);
                    rgba_stride = FFALIGN(frame->width, 64) * 4;
                    rgba = (uint8_t *)av_malloc((size_t)rgba_stride * frame->height);
                }
                uint8_t *dest[4] = {rgba};
                int strides[4] = {rgba_stride};
                sws_scale(sws, (const uint8_t *const *)frame->data, frame->linesize, 0, frame->height, dest, strides);
                sws_times[frames] = now(CLOCK_MONOTONIC) - decoded;
                sws_total += sws_times[frames];
            }
            if (hash) {
                for (int plane = 0; plane < 3; plane++) {
                    const int w = plane ? (frame->width + 1) / 2 : frame->width;
                    const int h = plane ? (frame->height + 1) / 2 : frame->height;
                    for (int y = 0; y < h; y++) {
                        const uint8_t *row = frame->data[plane] + (ptrdiff_t)y * frame->linesize[plane];
                        for (int x = 0; x < w; x++) fnv = (fnv ^ row[x]) * 0x100000001b3ULL;
                    }
                }
            }
            frames++;
            av_frame_unref(frame);
            start = now(CLOCK_MONOTONIC);
        }
    }
    const double wall = now(CLOCK_MONOTONIC) - wall_start, cpu = now(CLOCK_PROCESS_CPUTIME_ID) - cpu_start;

    qsort(decode_times, frames, sizeof(double), compare);
    printf("frames=%d wall=%.2fs fps=%.1f decode_ms_avg=%.2f p50=%.2f p95=%.2f p99=%.2f",
           frames, wall, frames / wall, 1000 * decode_total / frames,
           1000 * decode_times[frames / 2], 1000 * decode_times[frames * 95 / 100],
           1000 * decode_times[frames * 99 / 100]);
    if (sws) {
        qsort(sws_times, frames, sizeof(double), compare);
        printf(" sws_ms_avg=%.2f sws_p95=%.2f", 1000 * sws_total / frames, 1000 * sws_times[frames * 95 / 100]);
    }
    printf(" cpu=%.2fs", cpu);
    if (splitter) printf(" lost=%lld", (long long)splitter->LostFrames());
    if (hash) printf(" hash=%016llx", (unsigned long long)fnv);
    printf("\n");
    return 0;
}
