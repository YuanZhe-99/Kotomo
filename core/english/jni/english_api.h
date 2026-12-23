/* The narrow C interface of libkotomo_english.so for the mixed-input coordinator (core/mixed,
 * doc/en-us/engine-contract.md): a table of plain C functions. The library exports nothing besides
 * its JNI entry points; the app reads the table's address through English.kt (`api`) and hands it
 * to the coordinator's library with the engine's handle, so no symbol is resolved across
 * libraries (ADR-008).
 *
 * Plain C types only. Engine thread only. */

#ifndef KOTOMO_CORE_ENGLISH_JNI_ENGLISH_API_H_
#define KOTOMO_CORE_ENGLISH_JNI_ENGLISH_API_H_

#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

/** Names the layout of KotomoEnglishApi; a caller refuses a table with another version. */
#define KOTOMO_ENGLISH_API_VERSION 3u

/** Flags passed to `KotomoEnglishSuggestionSink` (API v3, T08-Q01). */
#define KOTOMO_ENGLISH_FLAG_EXACT 1u
#define KOTOMO_ENGLISH_FLAG_CORRECTION 2u
#define KOTOMO_ENGLISH_FLAG_COMPLETION 4u
#define KOTOMO_ENGLISH_FLAG_SPLIT 8u
#define KOTOMO_ENGLISH_FLAG_AUTOCORRECT 16u

/** Receives one spelling of a word as the dictionary writes it: ASCII `text` of `size` bytes (not
 * terminated), its unigram probability (0–255, higher is more common) and whether the dictionary
 * marks it possibly offensive. */
typedef void (*KotomoEnglishFormSink)(void* context, const char* text, size_t size,
                                      int probability, int sensitive);

/** Receives one LatinIME suggestion (API v3): ASCII `text` of `size` bytes (not terminated),
 * LatinIME's `score` (higher is better), and `KOTOMO_ENGLISH_FLAG_*` bitmask. */
typedef void (*KotomoEnglishSuggestionSink)(void* context, const char* text, size_t size,
                                            int32_t score, uint32_t flags);

/** The functions; every pointer is set. */
typedef struct KotomoEnglishApi {
  uint32_t version; /* KOTOMO_ENGLISH_API_VERSION */

  /** Looks `word` (lower-case ASCII letters, `size` bytes) up exactly, without correction, and
   * passes the dictionary's spellings of it (lower case, capitalized, upper case) to `sink`, most
   * probable first; nothing when it is not a word.
   * Inputs: `engine` is the handle EnglishJni.open returned, still open. */
  void (*lookup)(void* engine, const char* word, size_t size, void* context,
                 KotomoEnglishFormSink sink);

  /** Returns the conditional bigram probability (0..255, 0 if unknown/none) of `word` immediately
   * following `prev` in the dictionary (table version 2, T10-C04). */
  int (*bigram)(void* engine, const char* prev, size_t prev_size, const char* word,
                size_t word_size);

  /** Queries LatinIME's full suggestion engine (exact, spelling/proximity corrections, prefix
   * completions, and controlled two-word splits) for `word` (`size` bytes) with optional QWERTY
   * touch points (`xs`/`ys` in 1000x600 layout units, or NULL for key centres) and optional
   * previous word (`prev`/`prev_size`, or NULL/0). Passes up to `limit` unique suggestions to
   * `sink`, highest `score` first (table version 3, T08-Q01). */
  void (*suggest)(void* engine, const char* word, size_t size, const int32_t* xs,
                  const int32_t* ys, const char* prev, size_t prev_size, size_t limit,
                  void* context, KotomoEnglishSuggestionSink sink);
} KotomoEnglishApi;

/** Returns: the library's table; it lives as long as the library. */
const KotomoEnglishApi* KotomoEnglishGetApi(void);

#ifdef __cplusplus
}
#endif

#endif /* KOTOMO_CORE_ENGLISH_JNI_ENGLISH_API_H_ */
