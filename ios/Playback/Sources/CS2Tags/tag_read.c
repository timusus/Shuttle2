/* S2: the tag reader for local files (#590); see include/tag_read.h. */
#include "tag_read.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include <libavcodec/avcodec.h>
#include <libavformat/avformat.h>
#include <libavutil/dict.h>
#include <libavutil/mem.h>

typedef struct {
    AVFormatContext *fmt;
    AVIOContext *avio;
    FILE *file;
} TagFile;

static int file_read(void *opaque, uint8_t *buf, int size) {
    size_t n = fread(buf, 1, (size_t)size, (FILE *)opaque);
    return n > 0 ? (int)n : AVERROR_EOF;
}

static int64_t file_seek(void *opaque, int64_t offset, int whence) {
    FILE *file = (FILE *)opaque;
    if (whence & AVSEEK_SIZE) {
        off_t here = ftello(file);
        if (fseeko(file, 0, SEEK_END) != 0) return -1;
        off_t size = ftello(file);
        fseeko(file, here, SEEK_SET);
        return size;
    }
    if (fseeko(file, (off_t)offset, whence & ~AVSEEK_FORCE) != 0) return -1;
    return ftello(file);
}

static void tag_file_close(TagFile *t) {
    if (t->fmt) avformat_close_input(&t->fmt);
    if (t->avio) {
        av_freep(&t->avio->buffer);
        avio_context_free(&t->avio);
    }
    if (t->file) fclose(t->file);
    memset(t, 0, sizeof(*t));
}

/* Opens `path` and reads the container's header; 0 on success. */
static int tag_file_open(const char *path, TagFile *t) {
    memset(t, 0, sizeof(*t));
    av_log_set_level(AV_LOG_QUIET);
    t->file = fopen(path, "rb");
    if (!t->file) return -1;

    const int buf_size = 32 * 1024;
    uint8_t *buf = (uint8_t *)av_malloc(buf_size);
    if (!buf) { tag_file_close(t); return -1; }
    t->avio = avio_alloc_context(buf, buf_size, 0, t->file, file_read, NULL, file_seek);
    if (!t->avio) { av_free(buf); tag_file_close(t); return -1; }

    t->fmt = avformat_alloc_context();
    if (!t->fmt) { tag_file_close(t); return -1; }
    t->fmt->pb = t->avio;
    if (avformat_open_input(&t->fmt, NULL, NULL, NULL) < 0) {
        t->fmt = NULL; /* freed by avformat_open_input; the AVIO context is still ours */
        tag_file_close(t);
        return -1;
    }
    return 0;
}

static void report_tags(AVDictionary *dict, void *context, S2TagCallback on_tag) {
    const AVDictionaryEntry *entry = NULL;
    while ((entry = av_dict_iterate(dict, entry))) {
        if (entry->key && entry->value) on_tag(context, entry->key, entry->value);
    }
}

/* libavformat's mov demuxer drops the iTunes classical atoms, so a small bounded atom reader fills them in. */
#define MAX_BOXES_PER_LEVEL 4096
#define MAX_VALUE_BYTES 4096

#define FOURCC(a, b, c, d) (((uint32_t)(a) << 24) | ((uint32_t)(b) << 16) | ((uint32_t)(c) << 8) | (uint32_t)(d))

typedef struct {
    uint32_t type;
    int64_t payload; /* first byte after the header */
    int64_t end;     /* first byte after the box; never past the parent's end */
} Box;

/* Reads the box header at `pos` inside [pos, parent_end); 0 when it is well-formed and fits its parent. */
static int read_box(FILE *file, int64_t pos, int64_t parent_end, Box *box) {
    uint8_t h[16];
    if (pos < 0 || parent_end - pos < 8) return -1;
    if (fseeko(file, (off_t)pos, SEEK_SET) != 0 || fread(h, 1, 8, file) != 8) return -1;
    uint64_t size = ((uint64_t)h[0] << 24) | ((uint64_t)h[1] << 16) | ((uint64_t)h[2] << 8) | h[3];
    int64_t header = 8;
    box->type = FOURCC(h[4], h[5], h[6], h[7]);
    if (size == 1) {
        if (parent_end - pos < 16 || fread(h + 8, 1, 8, file) != 8) return -1;
        size = 0;
        for (int i = 8; i < 16; i++) size = (size << 8) | h[i];
        header = 16;
    } else if (size == 0) {
        size = (uint64_t)(parent_end - pos);
    }
    if (size < (uint64_t)header || size > (uint64_t)(parent_end - pos)) return -1;
    box->payload = pos + header;
    box->end = pos + (int64_t)size;
    return 0;
}

static int find_child(FILE *file, int64_t start, int64_t end, uint32_t type, Box *out) {
    int64_t pos = start;
    for (int i = 0; i < MAX_BOXES_PER_LEVEL && pos < end; i++) {
        Box box;
        if (read_box(file, pos, end, &box) != 0) return -1;
        if (box.type == type) { *out = box; return 0; }
        pos = box.end;
    }
    return -1;
}

/* The value of an ilst item's `data` child as text, or an integer written in decimal; 0 when there is one. */
static int read_item_value(FILE *file, const Box *item, char *out, size_t out_size) {
    Box data;
    if (find_child(file, item->payload, item->end, FOURCC('d', 'a', 't', 'a'), &data) != 0) return -1;
    int64_t length = data.end - data.payload - 8; /* version/flags and locale */
    if (length <= 0 || length > MAX_VALUE_BYTES) return -1;
    uint8_t buf[MAX_VALUE_BYTES + 8];
    if (fseeko(file, (off_t)data.payload, SEEK_SET) != 0 || fread(buf, 1, (size_t)length + 8, file) != (size_t)length + 8) return -1;
    uint32_t kind = ((uint32_t)buf[1] << 16) | ((uint32_t)buf[2] << 8) | buf[3];
    const uint8_t *value = buf + 8;
    if (kind == 1) {
        if ((size_t)length >= out_size) return -1;
        memcpy(out, value, (size_t)length);
        out[length] = 0;
        return strlen(out) == (size_t)length ? 0 : -1; /* an embedded NUL is not text */
    }
    if (kind == 21 && (length == 1 || length == 2 || length == 4 || length == 8)) {
        uint64_t n = 0;
        for (int64_t i = 0; i < length; i++) n = (n << 8) | value[i];
        snprintf(out, out_size, "%llu", (unsigned long long)n);
        return 0;
    }
    return -1;
}

static void report_classical_atoms(FILE *file, AVDictionary *existing, void *context, S2TagCallback on_tag) {
    static const struct { uint32_t atom; const char *key; } items[] = {
        { FOURCC(0xA9, 'w', 'r', 'k'), "work" },
        { FOURCC(0xA9, 'm', 'v', 'n'), "movementname" },
        { FOURCC(0xA9, 'm', 'v', 'i'), "movementnumber" },
        { FOURCC(0xA9, 'm', 'v', 'c'), "movementtotal" },
        { FOURCC('s', 'h', 'w', 'm'), "showmovement" },
    };
    if (fseeko(file, 0, SEEK_END) != 0) return;
    off_t size = ftello(file);
    if (size <= 0) return;

    Box moov, udta, meta, ilst;
    if (find_child(file, 0, size, FOURCC('m', 'o', 'o', 'v'), &moov) != 0) return;
    if (find_child(file, moov.payload, moov.end, FOURCC('u', 'd', 't', 'a'), &udta) != 0) return;
    if (find_child(file, udta.payload, udta.end, FOURCC('m', 'e', 't', 'a'), &meta) != 0) return;
    /* meta is a full box: four bytes of version and flags precede its children. */
    if (find_child(file, meta.payload + 4, meta.end, FOURCC('i', 'l', 's', 't'), &ilst) != 0) return;

    int64_t pos = ilst.payload;
    int seen = 0;
    for (int i = 0; i < MAX_BOXES_PER_LEVEL && pos < ilst.end; i++) {
        Box item;
        if (read_box(file, pos, ilst.end, &item) != 0) return;
        pos = item.end;
        for (size_t k = 0; k < sizeof(items) / sizeof(items[0]); k++) {
            if (items[k].atom != item.type || (seen & (1 << k))) continue;
            seen |= 1 << k;
            char value[MAX_VALUE_BYTES + 1];
            if (av_dict_get(existing, items[k].key, NULL, 0)) break;
            if (read_item_value(file, &item, value, sizeof(value)) == 0) on_tag(context, items[k].key, value);
        }
    }
}

int s2_read_tags(const char *path, void *context, S2TagCallback on_tag, S2AudioProperties *properties) {
    if (!path || !on_tag || !properties) return -1;
    memset(properties, 0, sizeof(*properties));

    TagFile t;
    if (tag_file_open(path, &t) != 0) return -1;

    int audio = av_find_best_stream(t.fmt, AVMEDIA_TYPE_AUDIO, -1, -1, NULL, 0);
    if (audio < 0 || t.fmt->duration == AV_NOPTS_VALUE || t.fmt->streams[audio]->codecpar->sample_rate == 0) {
        /* The header didn't say enough (a raw AAC stream, say): read a little of the audio. */
        (void)avformat_find_stream_info(t.fmt, NULL);
        audio = av_find_best_stream(t.fmt, AVMEDIA_TYPE_AUDIO, -1, -1, NULL, 0);
    }
    if (audio < 0) { tag_file_close(&t); return -2; }

    AVStream *stream = t.fmt->streams[audio];
    AVCodecParameters *par = stream->codecpar;
    if (t.fmt->duration != AV_NOPTS_VALUE && t.fmt->duration > 0) {
        properties->duration_ms = t.fmt->duration / (AV_TIME_BASE / 1000);
    } else if (stream->duration != AV_NOPTS_VALUE && stream->duration > 0) {
        properties->duration_ms = av_rescale_q(stream->duration, stream->time_base, (AVRational){1, 1000});
    }
    properties->sample_rate = par->sample_rate;
    properties->channels = par->ch_layout.nb_channels;
    /* FLAC and ALAC say their depth as the raw sample size; PCM's is its codec's. Lossy codecs have none. */
    properties->bit_depth = par->bits_per_raw_sample > 0 ? par->bits_per_raw_sample : av_get_bits_per_sample(par->codec_id);
    properties->bit_rate = par->bit_rate > 0 ? par->bit_rate : t.fmt->bit_rate;
    const char *codec = avcodec_get_name(par->codec_id);
    if (codec) strncpy(properties->codec, codec, sizeof(properties->codec) - 1);

    /* The container's tags first; Ogg and some Matroska files keep theirs on the stream. */
    report_tags(t.fmt->metadata, context, on_tag);
    report_tags(stream->metadata, context, on_tag);
    if (t.fmt->iformat && strstr(t.fmt->iformat->name, "mp4")) {
        report_classical_atoms(t.file, t.fmt->metadata, context, on_tag);
    }

    tag_file_close(&t);
    return 0;
}

int s2_read_picture(const char *path, uint8_t **data, size_t *size) {
    if (!path || !data || !size) return -1;
    *data = NULL;
    *size = 0;

    TagFile t;
    if (tag_file_open(path, &t) != 0) return -1;

    int found = -2;
    for (unsigned i = 0; i < t.fmt->nb_streams; i++) {
        AVStream *stream = t.fmt->streams[i];
        if (!(stream->disposition & AV_DISPOSITION_ATTACHED_PIC)) continue;
        AVPacket *picture = &stream->attached_pic;
        if (picture->size <= 0 || !picture->data) continue;
        uint8_t *copy = (uint8_t *)malloc((size_t)picture->size);
        if (!copy) break;
        memcpy(copy, picture->data, (size_t)picture->size);
        *data = copy;
        *size = (size_t)picture->size;
        found = 0;
        break;
    }
    tag_file_close(&t);
    return found;
}

void s2_free_picture(uint8_t *data) {
    free(data);
}
