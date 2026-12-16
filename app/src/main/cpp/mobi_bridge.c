/*
 * OpenLeaf JNI bridge over libmobi (0.14.0 T02).
 *
 * Parsing only.  NO decryption API is referenced here: USE_ENCRYPTION is not
 * defined in Android.mk, and every content path is gated by mobi_is_encrypted().
 * Encrypted documents are returned to Java as an opaque handle so that
 * MobiNative.read() can raise EncryptedDocumentException BEFORE any body parse.
 */
#include <jni.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <strings.h>
#include <android/log.h>
#include "mobi.h"
#include "index.h"

#define OL_MAX_TOC_ENTRIES 2048u
#define OL_MAX_TOC_LABEL_BYTES 1024u

typedef struct {
    char *label;
    size_t offset;
    uint32_t depth;
} OlTocEntry;

#define LOG_TAG "OpenLeafMobi"
#define OL_MAX_SEGMENT_BYTES (16u * 1024u * 1024u)
#define OL_MAX_TOTAL_BYTES   (64u * 1024u * 1024u)

typedef struct {
    MOBIData *m;
    MOBIRawml *rawml;   /* NULL until ensure_parsed() */
    char *title;        /* UTF-8, strdup'ed */
    char **segments;    /* UTF-8 plain text, one per reconstructed flow part */
    int count;
    int encrypted;
    int parsed;
} OlHandle;

/* ---------- helpers ---------- */

static OlHandle *as_handle(jlong h) {
    return (h == 0) ? NULL : (OlHandle *) (intptr_t) h;
}

static void free_handle(OlHandle *h) {
    int i;
    if (h == NULL) return;
    if (h->segments != NULL) {
        for (i = 0; i < h->count; i++) free(h->segments[i]);
        free(h->segments);
    }
    if (h->rawml != NULL) mobi_free_rawml(h->rawml);
    if (h->m != NULL) mobi_free(h->m);
    free(h->title);
    free(h);
}

/**
 * Convert UTF-8 bytes to a Java String without relying on NewStringUTF's
 * modified-UTF8 rules (raw markup may contain NUL / malformed sequences).
 * Invalid sequences become U+FFFD; surrogate pairs are encoded explicitly.
 */
typedef struct {
    size_t source_byte;
    size_t text_byte; /* SIZE_MAX when truncated or no text follows. */
    size_t utf16;     /* SIZE_MAX until resolved at a code point boundary. */
} OlTextAnchor;

static size_t decode_utf16(jchar *chars, const char *data, size_t len,
                           OlTextAnchor *anchors, size_t anchor_count) {
    size_t n = 0, i = 0, next = 0;
    for (size_t a = 0; a < anchor_count; a++) anchors[a].utf16 = SIZE_MAX;
    while (i < len) {
        while (next < anchor_count && anchors[next].text_byte <= i) {
            if (anchors[next].text_byte == i) anchors[next].utf16 = n;
            next++;
        }
        unsigned char c = (unsigned char) data[i];
        unsigned int cp;
        int extra;
        if (c < 0x80) {
            cp = c; extra = 0;
        } else if ((c & 0xE0) == 0xC0) {
            cp = c & 0x1Fu; extra = 1;
        } else if ((c & 0xF0) == 0xE0) {
            cp = c & 0x0Fu; extra = 2;
        } else if ((c & 0xF8) == 0xF0) {
            cp = c & 0x07u; extra = 3;
        } else {
            cp = 0xFFFDu; extra = 0;
        }
        i++;
        if (i + (size_t) extra > len) { cp = 0xFFFDu; extra = 0; }
        for (int k = 0; k < extra; k++) {
            unsigned char d = (unsigned char) data[i + k];
            if ((d & 0xC0) != 0x80) { cp = 0xFFFDu; extra = 0; break; }
            cp = (cp << 6) | (d & 0x3Fu);
        }
        i += (size_t) extra;
        if (cp > 0x10FFFFu || (cp >= 0xD800u && cp <= 0xDFFFu)) cp = 0xFFFDu;
        if (cp <= 0xFFFFu) {
            if (chars) chars[n] = (jchar) cp;
            n++;
        } else {
            cp -= 0x10000u;
            if (chars) {
                chars[n] = (jchar) (0xD800u + (cp >> 10));
                chars[n + 1] = (jchar) (0xDC00u + (cp & 0x3FFu));
            }
            n += 2;
        }
    }
    return n;
}

static jstring to_jstring(JNIEnv *env, const char *data, size_t len) {
    if (data == NULL || len == 0) return (*env)->NewStringUTF(env, "");
    if (len > (size_t)(INT32_MAX / 2) - 2) return NULL;
    jchar *chars = (jchar *) malloc((len + 2) * sizeof(jchar));
    if (chars == NULL) return NULL;
    size_t n = decode_utf16(chars, data, len, NULL, 0);
    jstring result = (*env)->NewString(env, chars, (jsize) n);
    free(chars);
    return result;
}

/** True when the tag should become a line break in plain text. */
static int break_tag(const char *tag, size_t len) {
    static const char *const names[] = {
        "br", "hr", "p", "/p", "div", "/div", "li", "/li", "tr", "/tr",
        "h1", "/h1", "h2", "/h2", "h3", "/h3", "h4", "/h4", "h5", "/h5",
        "h6", "/h6", "blockquote", "/blockquote", "mbp:pagebreak"
    };
    size_t k;
    if (len == 0 || len > 15) return 0;
    for (k = 0; k < sizeof(names) / sizeof(names[0]); k++) {
        const char *name = names[k];
        if (strlen(name) == len && strncasecmp(tag, name, len) == 0) return 1;
    }
    return 0;
}

/* Keep the existing minimal markup-to-text conversion for legacy book offsets. */

/** Optional anchors must be sorted by source_byte; offsets never change the output. */
static char *html_to_text(const unsigned char *src, size_t len, size_t budget,
                          OlTextAnchor *anchors, size_t anchor_count) {
    char *out;
    size_t n = 0, i = 0, next = 0, limit = len < budget ? len : budget;
    for (size_t a = 0; a < anchor_count; a++) anchors[a].text_byte = SIZE_MAX;
    if (limit == 0) return NULL;
    out = (char *) malloc(limit + 16);
    if (out == NULL) return NULL;
    while (i < limit) {
        size_t before = n;
        unsigned char c = src[i];
        if (c == '<') {
            size_t start = ++i;
            while (i < limit && src[i] != '>') i++;
            if (i < limit) {
                size_t tlen = i - start;
                while (tlen > 0 && (src[start] == ' ' || src[start] == '\t')) { start++; tlen--; }
                if (break_tag((const char *) src + start, tlen) && n > 0 && out[n - 1] != '\n') out[n++] = '\n';
                i++;
            }
        } else {
            /* Entities remain verbatim, as before. */
            if (c >= 0x20 || c == '\n' || c == '\r' || c == '\t') out[n++] = (char) c;
            i++;
        }
        size_t text_pos = c == '<' ? n : before;
        while (next < anchor_count && anchors[next].source_byte < i) {
            anchors[next++].text_byte = text_pos;
        }
    }
    for (size_t a = 0; a < next; a++) {
        if (anchors[a].text_byte >= n) anchors[a].text_byte = SIZE_MAX;
    }
    out[n] = '\0';
    return out;
}

/* ---------- lazy parse ---------- */

static int ensure_parsed(OlHandle *h) {
    MOBIPart *part;
    int n = 0, i = 0;
    size_t total = 0;
    MOBI_RET ret;
    if (h == NULL || h->encrypted) return 0;
    if (h->parsed) return h->count;
    h->parsed = 1;
    h->rawml = mobi_init_rawml(h->m);
    if (h->rawml == NULL) return 0;
    /* parse_toc=true, parse_dict=false, reconstruct=true (no decryption). */
    ret = mobi_parse_rawml_opt(h->rawml, h->m, true, false, true);
    if (ret != MOBI_SUCCESS) {
        __android_log_print(ANDROID_LOG_WARN, LOG_TAG, "rawml parse failed: %d", (int) ret);
        mobi_free_rawml(h->rawml);
        h->rawml = NULL;
        return 0;
    }
    for (part = h->rawml->flow; part != NULL; part = part->next) {
        if (part->data != NULL && part->size > 0) n++;
    }
    if (n == 0) return 0;
    h->segments = (char **) calloc((size_t) n, sizeof(char *));
    if (h->segments == NULL) return 0;
    for (part = h->rawml->flow; part != NULL && i < n; part = part->next) {
        size_t budget = OL_MAX_SEGMENT_BYTES;
        if (part->data == NULL || part->size == 0) continue;
        if (total >= OL_MAX_TOTAL_BYTES) break;
        if (OL_MAX_TOTAL_BYTES - total < budget) budget = OL_MAX_TOTAL_BYTES - total;
        h->segments[i] = html_to_text(part->data, part->size, budget, NULL, 0);
        if (h->segments[i] != NULL) {
            total += strlen(h->segments[i]);
            i++;
        }
    }
    h->count = i;
    return h->count;
}

static int toc_source_byte(const MOBIRawml *r, int kf8, const MOBIIndexEntry *e, size_t *target) {
    uint32_t fid, off, file, base, skeleton_len, frag_pos, frag_len;
    if (!kf8) {
        if (mobi_get_indxentry_tagvalue(&off, e, INDX_TAG_NCX_FILEPOS) != MOBI_SUCCESS || off >= r->flow->size) return 0;
        *target = off;
        return 1;
    }
    if (!r->frag || !r->frag->entries || !r->skel || !r->skel->entries ||
        mobi_get_indxentry_tagvalue(&fid, e, INDX_TAG_NCX_POSFID) != MOBI_SUCCESS || fid >= r->frag->entries_count ||
        mobi_get_indxentry_tagvalue(&off, e, INDX_TAG_NCX_POSOFF) != MOBI_SUCCESS) return 0;
    const MOBIIndexEntry *frag = &r->frag->entries[fid];
    if (mobi_get_indxentry_tagvalue(&file, frag, INDX_TAG_FRAG_FILE_NR) != MOBI_SUCCESS || file >= r->skel->entries_count ||
        mobi_get_indxentry_tagvalue(&frag_pos, frag, INDX_TAG_FRAG_POSITION) != MOBI_SUCCESS ||
        mobi_get_indxentry_tagvalue(&frag_len, frag, INDX_TAG_FRAG_LENGTH) != MOBI_SUCCESS || off >= frag_len) return 0;
    const MOBIIndexEntry *skel = &r->skel->entries[file];
    if (mobi_get_indxentry_tagvalue(&base, skel, INDX_TAG_SKEL_POSITION) != MOBI_SUCCESS ||
        mobi_get_indxentry_tagvalue(&skeleton_len, skel, INDX_TAG_SKEL_LENGTH) != MOBI_SUCCESS) return 0;
    uint64_t raw = (uint64_t) base + skeleton_len + frag_pos + off;
    if (raw >= r->flow->size) return 0;
    *target = (size_t) raw;
    return 1;
}

static int compare_toc_anchors(const void *left, const void *right) {
    size_t a = ((const OlTextAnchor *) left)->source_byte;
    size_t b = ((const OlTextAnchor *) right)->source_byte;
    return (a > b) - (a < b);
}

/* Output in publication order; individual offsets refer only to native segment zero. */
static size_t collect_toc(OlHandle *h, OlTocEntry *out, size_t capacity) {
    if (ensure_parsed(h) == 0) return 0;
    const MOBIRawml *r = h->rawml;
    const MOBIIndx *idx = r->ncx;
    if (!idx || !idx->entries || !idx->cncx_record || !r->flow || !r->flow->data || !r->flow->size) return 0;
    size_t limit = idx->entries_count;
    if (limit > capacity) limit = capacity;
    if (limit > OL_MAX_TOC_ENTRIES) limit = OL_MAX_TOC_ENTRIES;
    if (!limit) return 0;
    OlTextAnchor *anchors = calloc(limit, sizeof *anchors);
    if (!anchors) return 0;
    size_t count = 0;
    int kf8 = mobi_is_kf8(h->m);
    for (size_t i = 0; i < limit; i++) {
        size_t raw;
        uint32_t label, depth = 0;
        const MOBIIndexEntry *entry = &idx->entries[i];
        if (!toc_source_byte(r, kf8, entry, &raw) ||
            mobi_get_indxentry_tagvalue(&label, entry, INDX_TAG_NCX_TEXT_CNCX) != MOBI_SUCCESS) continue;
        char *title = mobi_get_cncx_string_utf8(idx->cncx_record, label, idx->encoding);
        if (!title || !*title || strlen(title) > OL_MAX_TOC_LABEL_BYTES) { free(title); continue; }
        mobi_get_indxentry_tagvalue(&depth, entry, INDX_TAG_NCX_LEVEL);
        anchors[count].source_byte = raw;
        out[count++] = (OlTocEntry) {title, raw, depth};
    }
    size_t kept = 0;
    if (count) {
        qsort(anchors, count, sizeof *anchors, compare_toc_anchors);
        char *text = html_to_text(r->flow->data, r->flow->size, OL_MAX_SEGMENT_BYTES, anchors, count);
        if (text && strcmp(text, h->segments[0]) == 0) {
            decode_utf16(NULL, text, strlen(text), anchors, count);
            for (size_t i = 0; i < count; i++) {
                OlTextAnchor key = {.source_byte = out[i].offset};
                const OlTextAnchor *match = bsearch(&key, anchors, count, sizeof *anchors, compare_toc_anchors);
                if (match && match->utf16 != SIZE_MAX) {
                    out[i].offset = match->utf16;
                    out[kept++] = out[i];
                } else free(out[i].label);
            }
        } else {
            for (size_t i = 0; i < count; i++) free(out[i].label);
        }
        free(text);
    }
    free(anchors);
    return kept;
}

/* ---------- JNI probes (T01, kept for QA) ---------- */

JNIEXPORT jboolean JNICALL
Java_org_openleaf_reader_MobiNative_available(JNIEnv *env, jclass clazz) {
    (void) env; (void) clazz;
    return JNI_TRUE;
}

JNIEXPORT jstring JNICALL
Java_org_openleaf_reader_MobiNative_version(JNIEnv *env, jclass clazz) {
    (void) clazz;
    const char *v = mobi_version();
    return (*env)->NewStringUTF(env, v == NULL ? "unknown" : v);
}

/* ---------- JNI parsing bridge (T02, signatures per design §5.4) ---------- */

JNIEXPORT jlong JNICALL
Java_org_openleaf_reader_MobiNative_nativeOpen(JNIEnv *env, jclass clazz, jstring path) {
    OlHandle *h;
    const char *chars;
    MOBI_RET ret;
    (void) clazz;
    if (path == NULL) return 0;
    h = (OlHandle *) calloc(1, sizeof(OlHandle));
    if (h == NULL) return 0;
    h->m = mobi_init();
    if (h->m == NULL) { free(h); return 0; }
    chars = (*env)->GetStringUTFChars(env, path, NULL);
    if (chars == NULL) { mobi_free(h->m); free(h); return 0; }
    ret = mobi_load_filename(h->m, chars);
    (*env)->ReleaseStringUTFChars(env, path, chars);
    if (ret != MOBI_SUCCESS) {
        __android_log_print(ANDROID_LOG_WARN, LOG_TAG, "load failed: %d", (int) ret);
        free_handle(h);
        return 0;
    }
    h->encrypted = mobi_is_encrypted(h->m) ? 1 : 0;
    h->title = mobi_meta_get_title(h->m); /* strdup'ed by libmobi, free()'d by us */
    return (jlong) (intptr_t) h;
}

JNIEXPORT jstring JNICALL
Java_org_openleaf_reader_MobiNative_nativeTitle(JNIEnv *env, jclass clazz, jlong handle) {
    OlHandle *h = as_handle(handle);
    (void) clazz;
    if (h == NULL || h->title == NULL) return (*env)->NewStringUTF(env, "");
    return to_jstring(env, h->title, strlen(h->title));
}

JNIEXPORT jint JNICALL
Java_org_openleaf_reader_MobiNative_nativeChapterCount(JNIEnv *env, jclass clazz, jlong handle) {
    (void) env; (void) clazz;
    return (jint) ensure_parsed(as_handle(handle));
}

JNIEXPORT jstring JNICALL
Java_org_openleaf_reader_MobiNative_nativeChapterText(JNIEnv *env, jclass clazz,
                                                     jlong handle, jint index) {
    OlHandle *h = as_handle(handle);
    (void) clazz;
    if (h == NULL || index < 0 || ensure_parsed(h) == 0 || index >= h->count) {
        return (*env)->NewStringUTF(env, "");
    }
    return to_jstring(env, h->segments[index], strlen(h->segments[index]));
}

JNIEXPORT jobjectArray JNICALL
Java_org_openleaf_reader_MobiNative_nativeToc(JNIEnv *env, jclass clazz, jlong handle) {
    (void) clazz;
    jclass type = (*env)->FindClass(env, "org/openleaf/reader/MobiNative$TocEntry");
    if (!type) return NULL;
    jmethodID init = (*env)->GetMethodID(env, type, "<init>", "(Ljava/lang/String;IJ)V");
    if (!init) return NULL;
    OlHandle *h = as_handle(handle);
    size_t capacity = ensure_parsed(h) && h->rawml->ncx ? h->rawml->ncx->entries_count : 0;
    if (capacity > OL_MAX_TOC_ENTRIES) capacity = OL_MAX_TOC_ENTRIES;
    OlTocEntry *items = capacity ? calloc(capacity, sizeof *items) : NULL;
    if (capacity && !items) {
        jclass oom = (*env)->FindClass(env, "java/lang/OutOfMemoryError");
        if (oom) (*env)->ThrowNew(env, oom, "MOBI table of contents");
        return NULL;
    }
    size_t count = items ? collect_toc(h, items, capacity) : 0;
    jobjectArray result = (*env)->NewObjectArray(env, (jsize) count, type, NULL);
    for (size_t i = 0; result && i < count; i++) {
        jstring label = to_jstring(env, items[i].label, strlen(items[i].label));
        if (!label) { result = NULL; break; }
        jobject entry = (*env)->NewObject(env, type, init, label,
                                           (jint) items[i].offset, (jlong) items[i].depth);
        (*env)->DeleteLocalRef(env, label);
        if (!entry) { result = NULL; break; }
        (*env)->SetObjectArrayElement(env, result, (jsize) i, entry);
        (*env)->DeleteLocalRef(env, entry);
        if ((*env)->ExceptionCheck(env)) result = NULL;
    }
    for (size_t i = 0; i < count; i++) free(items[i].label);
    free(items);
    return result;
}

JNIEXPORT jboolean JNICALL
Java_org_openleaf_reader_MobiNative_nativeIsEncrypted(JNIEnv *env, jclass clazz, jlong handle) {
    OlHandle *h = as_handle(handle);
    (void) env; (void) clazz;
    return (h != NULL && h->encrypted) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_org_openleaf_reader_MobiNative_nativeClose(JNIEnv *env, jclass clazz, jlong handle) {
    (void) env; (void) clazz;
    free_handle(as_handle(handle));
}
