# Software VC-1 decoding performance

Goal: play the VC-1 Blu-ray remuxes (the Planet Earth (2006) series) in real
time on the test TV through the FFmpeg software decoder, without dropped
frames. Every change is measured on the TV; a change without a measured,
real improvement is reverted and recorded under "Rejected".

**Status (2026-12-28):** real time, with headroom. In the app (release
build), S01E01 plays without dropped frames through every part tested,
including the hardest: 22:13–22:17, where the encoder used no B frames at
all (T12), and the highest bitrates (9:00, 15:14, 45:56). Starts and seeks
drop nothing either (T10). Decoding runs at ~31–33 fps on B-frame content
(needs 25), from 20.7 fps; rendering costs 2.3 ms instead of ~14 ms per
frame (T4). A timestamp bug that dropped every reference frame is fixed (F1).

## Facts (measured)

Checked on the TV and against the files, 2026-12-14.

**Content** (all checked episodes of Planet Earth S01 are the same):

- VC-1 Advanced Profile, level 3, 1920x1080, **25 fps interlaced** (top
  field first; every frame is coded interlaced), not 24p.
- Frame types in the first 60 s: 82 I, 464 P, 954 B (64 % B frames,
  GOP ~18 frames).
- Video bitrate ~23 Mbit/s in the first 146 s, ~31 Mbit/s in the benchmark
  sample (40 s from 1:00). DTS-HD HRA 5.1 audio (passthrough).
- Budget: **40 ms per frame**.
- **22:13–22:17 of S01E01 has no B frames** (frames per second there:
  20, 25, 13, 21, 25 I/P instead of the usual 9): the split decoder (T9)
  can't help, as both instances decode every P frame, and there is nothing
  for T7 to skip. That stretch decodes at 25.3 fps on an idle TV (1 or 2
  instances alike), ~19 fps in the app, where it used up 1.47 s of the
  decoder's lead. Found by its drops (98 frames playing straight through,
  before T11/T12); from 22:05–22:25: 26 I, 214 P, 258 B.

**Device** (Philips TA5, MediaTek MT9972 "merak"/mt5896):

- 4x Cortex-A73 (part 0xd09) at up to 2.0 GHz, schedutil. The cores stay at
  2.0 GHz while decoding (no throttling seen). NEON, VFPv4, idiv, ARMv8
  crypto/crc available in AArch32.
- 64-bit kernel, **32-bit userspace only**: abilist `armeabi-v7a,armeabi`,
  no `/system/bin/linker64`. An arm64 FFmpeg cannot be used.
- 2.8 GB RAM, ~400 MB free while idle and swap almost full: memory for
  extra decoded frames is limited.
- **No usable hardware VC-1 decoder.** The vendor XML
  (`media_codecs-mt5896.xml`) declares `c2.mtk.vc1.decoder` (type
  `video/VC1`), and `libcodec2_mtk_vdec.so` contains a VC-1 component
  factory, but the Codec2 HAL store does not register it
  (`lshal debug android.hardware.media.c2@1.1::IComponentStore/default`
  lists no vc1/wmv component) and the platform codec list has no VC-1
  entry. Most likely not licensed for this model; vendor properties can't
  be changed without root.

**FFmpeg build** (nextlib, FFmpeg 9.0.1, NDK r25c clang, `-O3`, ARM (not
Thumb) code, armv7-a + NEON):

- NEON is enabled (`vc1dsp_neon.S` is compiled in).
- FFmpeg's VC-1 decoder has **no threading**: 1 and 4 threads decode at the
  same speed (checked on x86-64), so it uses one core.
- **Timestamps:** VC-1 in Matroska is stored in `V_MS/VFW/FOURCC` mode,
  whose block timestamps are in decoding order (libavformat reports them as
  dts; reference frames have no pts). Media3's `MatroskaExtractor` passes
  them on unchanged and nextlib gave them to FFmpeg as pts, so every I/P
  frame came out 80 ms "older" than the B frames shown before it
  (B 160, B 200, P 120, …) and Media3 dropped it as late: about a third of
  all frames, however fast the decoder. Fixed (F1).
- The renderer (`ffmpegRenderFrame` in nextlib's `ffvideo.cpp`) converted
  every frame from YUV420P to RGBA with swscale (bilinear, same size) on
  ExoPlayer's playback thread and posted it to the `SurfaceView`: ~14 ms
  per frame in the app (swscale logs "No accelerated colorspace conversion
  found from yuv420p to rgba"). Now a YV12 plane copy (T4).

## Baseline

Decode only, on the TV (`vc1bench`, 998 frames, three runs):
**20.7 fps, 48.4 ms/frame** (p50 49.1, p95 58, p99 64 ms). The YUV to
RGBA conversion adds **9.4 ms/frame** (on another thread in the app).

In the app (debug build, S01E01 from the start, 109 s): 1236 frames
rendered, 1488 dropped (45 % shown). The first ~40 s show ~16 fps; after
that only ~8 fps, with up to 17 frames dropped in a row. Media3 drops input
up to the next keyframe when it falls behind (counted as dropped), throwing
away decoded frames, so being a little too slow is much worse than the
decode rate suggests. (The steady third of drops in the first part turned
out to be the timestamp bug, F1.)

Note: debug builds run Java in ART's interpreter (seen in simpleperf), so
the playback thread costs more there than in release builds.

Profile of the decoder (simpleperf, decode only):

| Share | Where |
|------:|-------|
| 32 % | bitstream / entropy / macroblock decoding (C) |
| 23 % | loop filter (+ overlap smoothing) |
| 20 % | motion compensation in NEON, MC setup |
| 16 % | **motion compensation in C**: `avg_vc1_mspel_mc*_16_c` (B frame bi-prediction has no NEON version) |
| 5 % | inverse transforms (NEON) |

Loop filter skipped everywhere (`skip_loop_filter=all`, not acceptable,
see T1): 28.2 fps. Skipped on P frames only (`nokey`): 22.8 fps, so most of
the filter's cost is in B frames.

## Theories

Open theories are sorted by effort (lowest first) and expected gain; done
and rejected ones keep their measurements.

### Open

| # | Theory | Effort | Expected gain |
|---|--------|--------|---------------|
| T2b | A newer NDK clang (r25c is clang 14). | Low–medium (flake + nextlib NDK pin) | 0–5 % (T2 showed tuning flags don't help) |
| T5 | Parallel decoding of whole GOPs (each instance starts at an I frame; open-GOP leading B frames decoded by the previous instance). Scales further than T9 (~1.9x with 2 cores vs 1.25x), and also on P-only stretches (22:13), but needs GOP detection, output reordering, more memory (frames of whole GOPs held back: ~3 MB each) and latency. Only needed if T11/T12's margin turns out too small (e.g. other VC-1 content). | High | up to ~2–3x |
| T6 | Row/slice threading inside FFmpeg's VC-1 decoder. Entropy decoding is sequential within a picture; would need major decoder changes. | Very high | uncertain |

### Done

| # | Change | Result |
|---|--------|--------|
| T12 | When the decoder's lead falls below 0.8 s, VC-1 also skips the loop filter of P frames (FFmpeg `skip_loop_filter=nokey`, per frame) until the lead is back above 1.2 s; the setting travels with each packet to every `SplitDecoder` instance, so their reference frames stay identical. The error accumulates in reference frames until the next I frame (every ~0.8 s here), and only while short of time; skipping B frames (T7) stays the last resort. | P-only stretch (`vc1bench`, 2 instances): **25.5 → 32.5 fps**. Quality on that stretch vs. full filtering: Y-PSNR 51.7 dB on average, 49.5 dB worst (178 frames). In the app through 22:14: the lead dips to 789 ms (87–102 ms without), fast mode on for 3.3 s; also after every start / seek, which builds the lead faster. |
| T11 | 40 input / 40 output buffers (was 16/16, T8): the decoder's lead over playback was capped at ~610 ms (16 frames), now ~1.56 s. | Through 22:14 in the app: 0 dropped (98 before), but the lead dipped to ~0.1 s, so T12 too. Native heap while playing 133 → 202 MB, app PSS 329 → 413 MB, MemAvailable ~695 MB. |
| T10 | After a start or seek, the FFmpeg video renderer reports ready only once the decoder is 700 ms ahead (capped at what 38 output buffers hold, from the shortest frame interval seen, so 60 fps can get there), or 3 s after the first frame is shown (not after the seek: loading the data doesn't count), or at the end of the stream; the decoder forgets the old position's output time on a flush. T7 no longer starts skipping while the decoder's newest frame is > 300 ms ahead (a late frame from the output queue started and stopped it on every frame), and stops at a 300 ms lead (was 500). | Start + 10 seeks: **0 dropped** (before: 38 at the start, 17–33 after 4 of 22 seeks). Seeks resume after 0.9–1.4 s (0.5–0.7 s before). With a 400 ms lead, 1 in ~5 seeks still dropped ~11 frames: playback sometimes starts ~280 ms past the position the renderer was reset to (where the audio starts?). Rick and Morty S01E02 (VC-1 1080p24 over WiFi), start + 11 seeks: 0 dropped, the lead reached within 0.14–0.28 s of the first frame; one seek before the timeout fix waited the full 3 s for the download and started with a 42 ms lead. |
| T4 | Render 8-bit 4:2:0 SDR frames as YV12 window buffers (plane copies, `av_image_copy_plane`) with the window's dataspace set (BT.709 / BT.601, limited range); rotated, HDR, full-range or other frames, and windows that don't take YV12, keep swscale → RGBA. | Rendering on the playback thread **~14 → 2.3 ms per frame** (average over 250 frames; max ~6 ms). Colors match FFmpeg's decode of the same frame (mean RGB 0.415/0.374/0.314 vs 0.410/0.378/0.315). 5 min from 10:45 (incl. 15:14): 0 dropped, ~1.5 of 4 cores idle. |
| T9 | Split the work over two decoder instances (`SplitDecoder`, nextlib `split_decoder.h`): both decode every reference frame (I/P), each non-reference (B) frame is decoded by one of them (`skip_frame=noref` on the other; packets not flagged as keyframes are dealt out alternately, which only affects the balance, not correctness), and their frames are merged per packet in display order. The helper runs on its own thread at most 4 packets behind. Anchors take 47 % of the decode time on the 2:00 sample (`skip_frame=noref` alone: 14.2 s of 30.3 s), so 2 instances can give at most ~1.36x. | Bit-exact (same `hash=1` for 1, 2 and 3 instances, 0 lost). 2:00 sample: **24.7 → 31.0 fps** (2 runs each); 3 instances 29.6 fps (the third copy of the anchor work costs more than it saves), so 2. Helper lag 8: 31.1, 4: 31.0, 2: 30.3 fps. **In the app: 0 dropped frames** in 0:00–2:50 (incl. the 2:00 part that dropped before), 9:46–11:56 and 39:48–42:00 (both hard parts); drops only in the first ~15 s after a seek (T10). Threads while playing: decoder 76 %, helper 73 %, playback 39 % (debug build) of one core each. |
| F1 | Pass VC-1 block timestamps to FFmpeg as dts and use `best_effort_timestamp` for the frame time (nextlib `ffvideo.cpp`, VC-1 only). Not a speed-up but the main cause of the drops. | `vc1bench ts=app` reproduces the bug (P frames 80 ms behind); `ts=dts` gives 40 ms steps. In the app, first 60 s: **0 dropped** (was 1 in 3), 25 fps shown. |
| T8 | 16 input / 16 output buffers for the FFmpeg video renderer (was 4/4): the decoder can work up to ~15 frames ahead and absorb runs of slow I/P frames (p95 ~53 ms vs 35 ms average). Costs up to ~12 more decoded frames (~37 MB, estimated; native heap while playing with T8 + T9: 107 MB, app PSS 357 MB). (An earlier try was masked by the F1 bug.) | In the app, first drop at ~120 s instead of ~78 s (0 dropped in 0–119 s). |
| T7 | Catch up by skipping non-reference frames instead of Media3's drop-to-keyframe: when output is > 20 ms late, nextlib sets FFmpeg `skip_frame=noref` until the decoder is ≥ 500 ms ahead of playback again; drop-to-keyframe is off for VC-1, since Matroska VFW VC-1 marks P frames as keyframes (resuming at one would decode without its reference: corruption until the next I frame). Packets that produce no frame are counted (sent − received − reorder delay) and reported as dropped frames, so the diagnostics see them. | In the hard part from 120 s: ~2 dropped/s with recovery (0 drops again at 160–170 s) instead of collapsing to ~9 fps. 170 s total: 4132 shown, 105 dropped (2.5 %). A first version used the head frame's `earlyUs` to detect recovery and never recovered: that is at most ~1 frame early however far the decoder is ahead (logged ≤ 68 ms); the decoder's lead is the right signal. |
| T3 | NEON `avg_vc1_mspel_mc*` (B frame bi-prediction was C, 16 % of decode time): FFmpeg patch `third_party/patches/ffmpeg/vc1-neon-avg-mspel.patch` gives the existing NEON `put` macros an `avg` variant (load dst, `vrhadd.u8`, store) plus `avg_pixels8x8`. | Bit-exact (`vc1bench hash=1`: same hash as C over 298 frames, with and without T1). Decode **25.0 → 28.5 fps** (40.0 → 35.1 ms/frame, three alternating runs each: 28.5, 28.5, 28.4). p95 unchanged at ~53 ms (I/P frames). |
| T1 | Skip the loop filter on B frames only: FFmpeg patch `third_party/patches/ffmpeg/vc1-skip-b-frame-loop-filter.patch` makes `skip_loop_filter >= noref` apply to B frames; nextlib sets it for VC-1. B frames are never references, so no drift. | Decode **20.8 → 24.9 fps** (48.2 → 40.1 ms/frame; three runs 24.8–25.0, unchanged without the option). Quality vs. full filtering (500 frames): I/P frames bit-identical, B frames 62.6 dB Y-PSNR on average, 51.9 dB worst (`skip_loop_filter=all`: 57.0 dB avg and drifting). |

Progress in the app (debug build, S01E01 from the start):

| Changes | Result |
|---------|--------|
| baseline | 1236 shown / 1488 dropped in 109 s |
| F1 + T1 | 0 dropped until ~60 s, then snowballing: 2087 / 641 in 110 s |
| + T3 | 0 dropped until ~78 s: 2999 / 466 in 139 s |
| + T8 | 0 dropped until ~120 s: 3154 / 324 in 139 s (snowballing after) |
| + T7 | 4132 / 105 in 170 s; drops only in 120–160 s, recovers |
| + T9 | 4231 / **0** in 170 s; also 0 at 9:46–11:56 and 39:48–42:00 (after seeking there; 21–69 dropped in the first seconds after the seek) |

Release build, 2026-12-28 (TV on WiFi, AC-3 re-encoding of the DTS track):

| Changes | Result |
|---------|--------|
| T1–T9 | Straight through 21:04–23:40: 98 dropped at 22:14–22:19; 38 dropped at the start, 17–33 after 4 of 22 seeks |
| + T4 | 0 dropped from 10:45 to 15:45 (incl. 15:14) and 45:15–46:55; still 98 at 22:14 |
| + T11 | 0 at 22:14 (lead down to ~0.1 s) |
| + T12, T10 | 0 at 22:14 (lead down to 0.79 s); start + 10 seeks: 0 |

Decode speed with F1 + T1 + T3 (single instance, `vc1bench` on 30 s
samples of S01E01):
2:00 (35.9 Mbit/s) 24.4 fps, 10:00 (37.5) 25.7, 15:00 (33.2) 27.6,
20:00 (31.4) 28.0, 40:00 (37.7) 25.5; the 1:00 sample 28.5. The hardest
parts still need ~30 % more. What is left in the profile: 45 % entropy /
macroblock decoding (serial C), 31 % motion compensation (NEON), 11 %
loop filter of I/P frames, 8 % inverse transforms: single-thread work won't
give 30 %, so the next step was using more cores (T9, then T5 if needed).
Most GOPs are open
(38 of 40 entry points in the 2:00 sample have `ClosedEntry=0`), so the
leading B frames of a GOP need the previous GOP's last reference frame.

### Rejected

| Theory | Why |
|--------|-----|
| Use the TV's hardware VC-1 decoder | Not registered by the Codec2 HAL (see Facts). |
| arm64 FFmpeg build | 32-bit userspace only. |
| More FFmpeg threads | The VC-1 decoder is single threaded. |
| Skip the loop filter on all frames (`skip_loop_filter=all`, 28.2 fps) or on P frames, always | Reference frames would no longer match the encoder: blocking accumulates until the next I frame. (Used only while short of time: T12.) |
| T2: `--cpu=cortex-a73` (`-mcpu=cortex-a73`) | 24.7 vs 25.0 fps with T1 (three alternating runs each): no gain. Not applied. (ARM vs Thumb: FFmpeg already builds ARM code.) |
| More input/output buffers for the FFmpeg video renderer (4/4 → 16/16) | Same drops in the app (the drops then were F1); decoder utilization unchanged. Reverted. (Later done as T8, then T11.) |
| FFmpeg's unchecked bitstream reader in `vc1_block.c` (`UNCHECKED_BITSTREAM_READER`) | P-only stretch: 40.0–40.9 → 39.2–39.9 ms/frame (~2.5 %, bit-exact): not worth giving up the bounds checks. |
| Higher priority for the decoder threads (`THREAD_PRIORITY_URGENT_DISPLAY`, helper `setpriority(-8)`) | Through 22:14 the lead dipped to 87 ms vs 102 ms: no gain. |

## Other VC-1 content

**Rick and Morty S01E01** (checked 2026-12-14): VC-1 Advanced Profile L3,
1920x1080, **progressive 23.976 fps**, ~12 Mbit/s video, all GOPs closed,
and the stream has the **loop filter off** (sequence header `LoopFilter=0`),
so T1 changes nothing here. Same Matroska VFW timestamps as Planet Earth
(F1 needed: output 41.7 ms steps), but only I frames are flagged as
keyframes (P frames are not), so T9 also deals P frames out; that only
affects the balance (anchors are decoded by both instances).

- Decode (60 s from 5:00): 76.1 fps single instance, 80.8 fps with two:
  3x real time, animation is cheap to decode. Output bit-identical for 1
  and 2 instances and with T1's option (`hash=1`, 400 frames, 0 lost).
- In the app: 0:00–1:50 1 dropped frame (at ~55 s, with the decoder
  threads at ~42 % of a core, so not decoding speed; not investigated),
  10:08–11:30 after seeking 0 dropped. 23.976 fps still gets 3:2 pulldown
  on this 60 Hz display (see AGENTS.md).

## Tools

- `tools/vc1bench/vc1bench.cc` + `run.sh`: decode benchmark on the TV with
  the app's FFmpeg libraries (or another build via `FFMPEG_LIBS`), decode
  only or with the renderer's RGBA conversion (`sws=rgba`); `split=N` uses
  nextlib's `SplitDecoder`; `hash=1` hashes all decoded pixels (check that
  an optimization is exact); `ts=app|dts`, `print=N` show output
  timestamps; other `key=value` options go to the FFmpeg decoder. Packets
  are read into memory first, so only decoding is timed.
- `tools/vc1bench/build-ffmpeg.sh`: minimal, unstripped armv7 FFmpeg with
  the same version and flags as nextlib (decodes at the same speed), builds
  in ~10 s: for simpleperf and FFmpeg experiments.
- `tools/vc1bench/playtest.sh <url> [seconds] [seeks]`: plays a URL from
  the start in the debug build (debug-only `play_url` launch extra),
  optionally skips ahead `seeks` x 30 s, and prints the player's stats lines
  (rendered / dropped frames every 10 s) and the busiest threads. Debug
  builds interpret Java, so the playback thread costs more than in release.
- More test samples: 30 s of video at 2:00, 10:00, 15:00, 20:00 and 40:00
  (`seg_<seconds>.mkv`, same command).
- Test sample: 40 s of S01E01 from 1:00, video only
  (`ffmpeg -ss 60 -i <episode> -t 40 -map 0:v -c copy pe01_v40.mkv`),
  pushed to `/data/local/tmp/vc1bench/`.
- Profile: `adb shell 'cd /data/local/tmp/vc1bench && LD_LIBRARY_PATH=.
  simpleperf record -g ./vc1bench pe01_v40.mkv 500'`, then
  `simpleperf report`.
