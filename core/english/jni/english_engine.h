// What english_jni.cpp and english_api.cc share: the engine behind a handle, and the exact lookup
// the coordinator asks for.

#ifndef KOTOMO_CORE_ENGLISH_JNI_ENGLISH_ENGINE_H_
#define KOTOMO_CORE_ENGLISH_JNI_ENGLISH_ENGINE_H_

#include <memory>
#include <string_view>

#include "dictionary/interface/dictionary_structure_with_buffer_policy.h"
#include "english_api.h"
#include "suggest/core/dictionary/dictionary.h"
#include "suggest/core/layout/proximity_info.h"
#include "suggest/core/session/dic_traverse_session.h"

namespace kotomo::english {

/// Holds one opened dictionary with the session and key geometry its suggestions use.
struct Engine {
    std::unique_ptr<latinime::Dictionary> dictionary;
    std::unique_ptr<latinime::ProximityInfo> proximity;
    latinime::DicTraverseSession *session = nullptr;

    ~Engine() { latinime::DicTraverseSession::releaseSessionInstance(session); }
};

/// Opens a LatinIME dictionary file into a standalone `Engine` (including built-in QWERTY
/// `ProximityInfo` and `DicTraverseSession`) without needing a JVM, for host tests and tools.
/// Returns: nullptr if the file cannot be mapped or opened.
std::unique_ptr<Engine> OpenHost(const char *path);

/// Looks a word up exactly in a dictionary and passes its spellings to `sink`.
/// Inputs: `word` in lower-case ASCII letters, at most MAX_WORD_LENGTH; anything else finds
///   nothing.
/// Side effects: calls `sink` once per spelling the dictionary holds (as typed, capitalized, upper
///   case), most probable first; blacklisted entries and non-words are left out.
/// Notes: one trie walk per spelling, no scan and no suggestion search; the host's coordinator
///   tests call it on a dictionary opened without a JVM.
void Lookup(const latinime::DictionaryStructureWithBufferPolicy *dictionary, std::string_view word,
        void *context, KotomoEnglishFormSink sink);

/// Returns the conditional bigram probability (0..255, or 0 if not present) of `word` following
/// `prev` in `dictionary` (API v2, T10-C04).
int Bigram(const latinime::DictionaryStructureWithBufferPolicy *dictionary, std::string_view prev,
        std::string_view word);

/// Queries LatinIME's full suggestion engine on `engine` without touching a JVM (API v3, T08-Q01).
/// Inputs: `xs`/`ys` are optional QWERTY 1000x600 coordinates (same length as `word`, or nullptr);
///   `prev` is optional preceding word; emits at most `limit` unique non-offensive suggestions.
void Suggest(Engine *engine, std::string_view word, const int32_t *xs, const int32_t *ys,
        std::string_view prev, size_t limit, void *context, KotomoEnglishSuggestionSink sink);

} // namespace kotomo::english

#endif // KOTOMO_CORE_ENGLISH_JNI_ENGLISH_ENGINE_H_
