// The coordinator's questions to the English dictionary; see english_api.h.

#include "english_api.h"

#include <sys/stat.h>

#include <algorithm>
#include <cstdint>
#include <cstring>
#include <limits>
#include <memory>
#include <string>
#include <type_traits>
#include <vector>

#include "defines.h"
#include "dictionary/property/ngram_context.h"
#include "dictionary/property/word_attributes.h"
#include "dictionary/structure/dictionary_structure_with_buffer_policy_factory.h"
#include "english_engine.h"
#include "suggest/core/dictionary/dictionary.h"
#include "suggest/core/layout/proximity_info.h"
#include "suggest/core/result/suggestion_results.h"
#include "suggest/core/session/dic_traverse_session.h"
#include "suggest/core/suggest_options.h"
#include "utils/int_array_view.h"

namespace kotomo::english {
namespace {

constexpr int kKeyWidth = 100;
constexpr int kKeyHeight = 150;
constexpr int kKeyboardWidth = 10 * kKeyWidth;
constexpr int kKeyboardHeight = 4 * kKeyHeight;
constexpr int kGridWidth = 32;
constexpr int kGridHeight = 16;
constexpr float kSearchDistance = 1.2f;

struct Key {
    int x, y, width, height, code;

    int squaredDistanceToEdge(int px, int py) const {
        const int edgeX = px < x ? x : std::min(px, x + width);
        const int edgeY = py < y ? y : std::min(py, y + height);
        const int dx = px - edgeX;
        const int dy = py - edgeY;
        return dx * dx + dy * dy;
    }
};

std::vector<Key> QwertyKeys() {
    static const char *const kRows[] = {"qwertyuiop", "asdfghjkl", "zxcvbnm"};
    static const int kOffsets[] = {0, kKeyWidth / 2, kKeyWidth * 3 / 2};
    std::vector<Key> keys;
    for (int row = 0; row < 3; ++row) {
        int x = kOffsets[row];
        for (const char *c = kRows[row]; *c; ++c, x += kKeyWidth) {
            keys.push_back({x, row * kKeyHeight, kKeyWidth, kKeyHeight, *c});
        }
    }
    keys.push_back({kKeyWidth * 5 / 2, 3 * kKeyHeight, kKeyWidth * 5, kKeyHeight, ' '});
    return keys;
}

/// Minimal in-process JNIEnv shim backed by C++ vectors so LatinIME's `Dictionary`,
/// `ProximityInfo`, and `SuggestionResults::outputSuggestions` run cleanly without a JVM or
/// modifying upstream HeliBoard sources.
struct NativeJniBuffer {
    jint *ints = nullptr;
    jfloat *floats = nullptr;
    jsize size = 0;
};

jclass JNICALL ShimFindClass(JNIEnv *, const char *) { return nullptr; }
void JNICALL ShimExceptionClear(JNIEnv *) {}
jsize JNICALL ShimGetArrayLength(JNIEnv *, jarray arr) {
    return arr ? reinterpret_cast<const NativeJniBuffer *>(arr)->size : 0;
}
void JNICALL ShimGetIntArrayRegion(JNIEnv *, jintArray arr, jsize start, jsize len, jint *buf) {
    if (!arr || !buf || len <= 0) return;
    const auto *b = reinterpret_cast<const NativeJniBuffer *>(arr);
    if (b->ints && start >= 0 && start + len <= b->size) {
        std::memcpy(buf, b->ints + start, static_cast<size_t>(len) * sizeof(jint));
    }
}
void JNICALL ShimGetFloatArrayRegion(JNIEnv *, jfloatArray arr, jsize start, jsize len,
        jfloat *buf) {
    if (!arr || !buf || len <= 0) return;
    const auto *b = reinterpret_cast<const NativeJniBuffer *>(arr);
    if (b->floats && start >= 0 && start + len <= b->size) {
        std::memcpy(buf, b->floats + start, static_cast<size_t>(len) * sizeof(jfloat));
    }
}
void JNICALL ShimSetIntArrayRegion(JNIEnv *, jintArray arr, jsize start, jsize len,
        const jint *buf) {
    if (!arr || !buf || len <= 0) return;
    auto *b = reinterpret_cast<NativeJniBuffer *>(arr);
    if (b->ints && start >= 0 && start + len <= b->size) {
        std::memcpy(b->ints + start, buf, static_cast<size_t>(len) * sizeof(jint));
    }
}
void JNICALL ShimSetFloatArrayRegion(JNIEnv *, jfloatArray arr, jsize start, jsize len,
        const jfloat *buf) {
    if (!arr || !buf || len <= 0) return;
    auto *b = reinterpret_cast<NativeJniBuffer *>(arr);
    if (b->floats && start >= 0 && start + len <= b->size) {
        std::memcpy(b->floats + start, buf, static_cast<size_t>(len) * sizeof(jfloat));
    }
}

JNIEnv *BufferEnv() {
    using NativeTable = std::remove_const_t<std::remove_pointer_t<decltype(JNIEnv{}.functions)>>;
    static const NativeTable kTable = []() {
        NativeTable t{};
        t.FindClass = ShimFindClass;
        t.ExceptionClear = ShimExceptionClear;
        t.GetArrayLength = ShimGetArrayLength;
        t.GetIntArrayRegion = ShimGetIntArrayRegion;
        t.GetFloatArrayRegion = ShimGetFloatArrayRegion;
        t.SetIntArrayRegion = ShimSetIntArrayRegion;
        t.SetFloatArrayRegion = ShimSetFloatArrayRegion;
        return t;
    }();
    static JNIEnv kEnv = []() {
        JNIEnv e{};
        e.functions = &kTable;
        return e;
    }();
    return &kEnv;
}

jintArray AsIntArray(NativeJniBuffer *buf) { return reinterpret_cast<jintArray>(buf); }
jfloatArray AsFloatArray(NativeJniBuffer *buf) { return reinterpret_cast<jfloatArray>(buf); }

std::unique_ptr<latinime::ProximityInfo> BuildQwertyProximity() {
    const std::vector<Key> keys = QwertyKeys();
    const int cellWidth = (kKeyboardWidth + kGridWidth - 1) / kGridWidth;
    const int cellHeight = (kKeyboardHeight + kGridHeight - 1) / kGridHeight;
    const int threshold = static_cast<int>(kKeyWidth * kSearchDistance);
    std::vector<jint> proximityChars(kGridWidth * kGridHeight * MAX_PROXIMITY_CHARS_SIZE,
            NOT_A_CODE_POINT);
    for (int cell = 0; cell < kGridWidth * kGridHeight; ++cell) {
        const int cx = (cell % kGridWidth) * cellWidth + cellWidth / 2;
        const int cy = (cell / kGridWidth) * cellHeight + cellHeight / 2;
        int count = 0;
        for (const Key &key : keys) {
            if (count < MAX_PROXIMITY_CHARS_SIZE &&
                    key.squaredDistanceToEdge(cx, cy) < threshold * threshold) {
                proximityChars[cell * MAX_PROXIMITY_CHARS_SIZE + count++] = key.code;
            }
        }
    }
    std::vector<jint> xs, ys, widths, heights, codes;
    for (const Key &key : keys) {
        xs.push_back(key.x);
        ys.push_back(key.y);
        widths.push_back(key.width);
        heights.push_back(key.height);
        codes.push_back(key.code);
    }
    NativeJniBuffer bProx{proximityChars.data(), nullptr, static_cast<jsize>(proximityChars.size())};
    NativeJniBuffer bXs{xs.data(), nullptr, static_cast<jsize>(xs.size())};
    NativeJniBuffer bYs{ys.data(), nullptr, static_cast<jsize>(ys.size())};
    NativeJniBuffer bW{widths.data(), nullptr, static_cast<jsize>(widths.size())};
    NativeJniBuffer bH{heights.data(), nullptr, static_cast<jsize>(heights.size())};
    NativeJniBuffer bC{codes.data(), nullptr, static_cast<jsize>(codes.size())};
    return std::make_unique<latinime::ProximityInfo>(
            BufferEnv(), kKeyboardWidth, kKeyboardHeight, kGridWidth, kGridHeight, kKeyWidth,
            kKeyHeight, AsIntArray(&bProx), static_cast<int>(keys.size()), AsIntArray(&bXs),
            AsIntArray(&bYs), AsIntArray(&bW), AsIntArray(&bH), AsIntArray(&bC),
            nullptr, nullptr, nullptr);
}

/// Holds one spelling found.
struct Form {
    std::string text;
    int probability;
    bool sensitive;
};

/// Appends `spelling` when the dictionary holds exactly it as a word.
void Add(const latinime::DictionaryStructureWithBufferPolicy *dictionary,
        const std::string &spelling, std::vector<Form> *forms) {
    const std::vector<int> points(spelling.begin(), spelling.end());
    const int id = dictionary->getWordId(latinime::CodePointArrayView(points),
            false /* forceLowerCaseSearch */);
    if (id == NOT_A_WORD_ID) return;
    const auto attributes = dictionary->getWordAttributesInContext(
            latinime::WordIdArrayView(), id, nullptr /* multiBigramMap */);
    if (attributes.isNotAWord() || attributes.isBlacklisted()) return;
    forms->push_back({spelling, attributes.getProbability(), attributes.isPossiblyOffensive()});
}

void ApiLookup(void *engine, const char *word, size_t size, void *context,
        KotomoEnglishFormSink sink) {
    const auto *const opened = static_cast<const Engine *>(engine);
    if (!opened || !opened->dictionary) return;
    Lookup(opened->dictionary->getDictionaryStructurePolicy(), std::string_view(word, size),
            context, sink);
}

int ApiBigram(void *engine, const char *prev, size_t prev_size, const char *word,
        size_t word_size) {
    const auto *const opened = static_cast<const Engine *>(engine);
    if (!opened || !opened->dictionary) return 0;
    return Bigram(opened->dictionary->getDictionaryStructurePolicy(),
            std::string_view(prev, prev_size), std::string_view(word, word_size));
}

void ApiSuggest(void *engine, const char *word, size_t size, const int32_t *xs,
        const int32_t *ys, const char *prev, size_t prev_size, size_t limit, void *context,
        KotomoEnglishSuggestionSink sink) {
    auto *const opened = static_cast<Engine *>(engine);
    if (!opened || !sink) return;
    Suggest(opened, std::string_view(word ? word : "", word ? size : 0), xs, ys,
            std::string_view(prev ? prev : "", prev ? prev_size : 0), limit, context, sink);
}

const KotomoEnglishApi kApi = {KOTOMO_ENGLISH_API_VERSION, ApiLookup, ApiBigram, ApiSuggest};

} // namespace

std::unique_ptr<Engine> OpenHost(const char *path) {
    if (!path) return nullptr;
    struct stat info {};
    if (stat(path, &info) != 0 || info.st_size <= 0 ||
            info.st_size > std::numeric_limits<int32_t>::max()) {
        return nullptr;
    }
    const int size = static_cast<int>(info.st_size);
    auto policy = latinime::DictionaryStructureWithBufferPolicyFactory::newPolicyForExistingDictFile(
            path, 0, size, false /* isUpdatable */);
    if (!policy) return nullptr;
    auto engine = std::make_unique<Engine>();
    engine->dictionary.reset(new latinime::Dictionary(BufferEnv(), std::move(policy)));
    engine->proximity = BuildQwertyProximity();
    if (!engine->proximity) return nullptr;
    engine->session = static_cast<latinime::DicTraverseSession *>(
            latinime::DicTraverseSession::getSessionInstance(BufferEnv(), nullptr, size));
    return engine;
}

void Lookup(const latinime::DictionaryStructureWithBufferPolicy *dictionary, std::string_view word,
        void *context, KotomoEnglishFormSink sink) {
    if (word.empty() || word.size() > MAX_WORD_LENGTH) return;
    if (!std::all_of(word.begin(), word.end(), [](char c) { return c >= 'a' && c <= 'z'; })) return;
    std::vector<Form> forms;
    std::string spelling(word);
    Add(dictionary, spelling, &forms);
    spelling[0] = static_cast<char>(spelling[0] - 'a' + 'A');
    Add(dictionary, spelling, &forms);
    if (spelling.size() > 1) {
        for (char &c : spelling) c = c >= 'a' && c <= 'z' ? static_cast<char>(c - 'a' + 'A') : c;
        Add(dictionary, spelling, &forms);
    }
    std::stable_sort(forms.begin(), forms.end(),
            [](const Form &a, const Form &b) { return a.probability > b.probability; });
    for (const Form &form : forms) {
        sink(context, form.text.data(), form.text.size(), form.probability, form.sensitive ? 1 : 0);
    }
}

int Bigram(const latinime::DictionaryStructureWithBufferPolicy *dictionary, std::string_view prev,
        std::string_view word) {
    if (!dictionary || prev.empty() || word.empty() ||
            prev.size() > MAX_WORD_LENGTH || word.size() > MAX_WORD_LENGTH) {
        return 0;
    }
    const std::vector<int> prev_pts(prev.begin(), prev.end());
    const int prev_id = dictionary->getWordId(latinime::CodePointArrayView(prev_pts),
            true /* forceLowerCaseSearch */);
    if (prev_id == NOT_A_WORD_ID) return 0;
    const std::vector<int> word_pts(word.begin(), word.end());
    int word_id = dictionary->getWordId(latinime::CodePointArrayView(word_pts), false);
    if (word_id == NOT_A_WORD_ID) {
        word_id = dictionary->getWordId(latinime::CodePointArrayView(word_pts), true);
    }
    if (word_id == NOT_A_WORD_ID) return 0;
    const auto attributes = dictionary->getWordAttributesInContext(
            latinime::WordIdArrayView(&prev_id, 1), word_id, nullptr /* multiBigramMap */);
    if (attributes.isNotAWord() || attributes.isBlacklisted()) return 0;
    return attributes.getProbability();
}

void Suggest(Engine *engine, std::string_view word, const int32_t *xs, const int32_t *ys,
        std::string_view prev, size_t limit, void *context, KotomoEnglishSuggestionSink sink) {
    if (!engine || !engine->dictionary || !engine->proximity || !engine->session || !sink) return;
    if (limit == 0 || word.empty() || word.size() > MAX_WORD_LENGTH ||
            prev.size() > MAX_WORD_LENGTH) {
        return;
    }
    std::vector<int> input;
    input.reserve(word.size());
    for (const unsigned char c : word) {
        if (c < 0x20 || c > 0x7e) return;
        input.push_back(static_cast<int>(c));
    }
    std::vector<int> prev_pts;
    prev_pts.reserve(prev.size());
    for (const unsigned char c : prev) {
        if (c < 0x20 || c > 0x7e) {
            prev_pts.clear();
            break;
        }
        prev_pts.push_back(static_cast<int>(c));
    }
    std::vector<int> x(input.size(), NOT_A_COORDINATE);
    std::vector<int> y(input.size(), NOT_A_COORDINATE);
    if (xs && ys) {
        for (size_t i = 0; i < input.size(); ++i) {
            x[i] = static_cast<int>(xs[i]);
            y[i] = static_cast<int>(ys[i]);
        }
    }
    std::vector<int> times(input.size(), 0);
    std::vector<int> pointer_ids(input.size(), 0);
    // SuggestOptions: not gesture, no full edit distance, block offensive words, no space-aware
    // gesture, locale weight 1.0 (in thousandths).
    const int options[] = {0, 0, 1, 0, 1000};
    const latinime::SuggestOptions suggest_options(options, NELEMS(options));
    const latinime::NgramContext ngram = prev_pts.empty()
            ? latinime::NgramContext()
            : latinime::NgramContext(prev_pts.data(), static_cast<int>(prev_pts.size()),
                      false /* isBeginningOfSentence */);
    latinime::SuggestionResults results(MAX_RESULTS);
    engine->dictionary->getSuggestions(engine->proximity.get(), engine->session, x.data(), y.data(),
            times.data(), pointer_ids.data(), input.data(), static_cast<int>(input.size()), &ngram,
            &suggest_options, NOT_A_WEIGHT_OF_LANG_MODEL_VS_SPATIAL_MODEL, &results);

    jint out_count = 0;
    std::vector<jint> out_points(MAX_WORD_LENGTH * MAX_RESULTS, 0);
    std::vector<jint> out_scores(MAX_RESULTS, 0);
    std::vector<jint> out_spaces(MAX_RESULTS, NOT_AN_INDEX);
    std::vector<jint> out_types(MAX_RESULTS, 0);
    jint out_conf = 0;
    jfloat out_weight = 0.0f;

    NativeJniBuffer bCount{&out_count, nullptr, 1};
    NativeJniBuffer bPoints{out_points.data(), nullptr, static_cast<jsize>(out_points.size())};
    NativeJniBuffer bScores{out_scores.data(), nullptr, static_cast<jsize>(out_scores.size())};
    NativeJniBuffer bSpaces{out_spaces.data(), nullptr, static_cast<jsize>(out_spaces.size())};
    NativeJniBuffer bTypes{out_types.data(), nullptr, static_cast<jsize>(out_types.size())};
    NativeJniBuffer bConf{&out_conf, nullptr, 1};
    NativeJniBuffer bWeight{nullptr, &out_weight, 1};

    results.outputSuggestions(BufferEnv(), AsIntArray(&bCount), AsIntArray(&bPoints),
            AsIntArray(&bScores), AsIntArray(&bSpaces), AsIntArray(&bTypes), AsIntArray(&bConf),
            AsFloatArray(&bWeight));

    const int count = std::min(static_cast<int>(out_count), MAX_RESULTS);
    std::vector<int> order;
    order.reserve(static_cast<size_t>(std::max(0, count)));
    for (int i = 0; i < count; ++i) order.push_back(i);
    std::stable_sort(order.begin(), order.end(),
            [&](int a, int b) { return out_scores[a] > out_scores[b]; });

    std::vector<std::string> emitted;
    for (const int idx : order) {
        if (emitted.size() >= limit) break;
        const int type = out_types[idx];
        if ((type & latinime::Dictionary::KIND_FLAG_POSSIBLY_OFFENSIVE) != 0) continue;
        const jint *ptr = &out_points[static_cast<size_t>(idx) * MAX_WORD_LENGTH];
        std::string text;
        bool valid_ascii = true;
        for (int k = 0; k < MAX_WORD_LENGTH && ptr[k] != 0; ++k) {
            const int cp = ptr[k];
            if (cp < 0x20 || cp > 0x7e) {
                valid_ascii = false;
                break;
            }
            text.push_back(static_cast<char>(cp));
        }
        if (!valid_ascii || text.empty()) continue;
        if (std::find(emitted.begin(), emitted.end(), text) != emitted.end()) continue;
        emitted.push_back(text);

        uint32_t flags = 0;
        const int kind = type & latinime::Dictionary::KIND_MASK_KIND;
        if ((type & latinime::Dictionary::KIND_FLAG_EXACT_MATCH) != 0) {
            flags |= KOTOMO_ENGLISH_FLAG_EXACT;
        }
        if (kind == latinime::Dictionary::KIND_COMPLETION) {
            flags |= KOTOMO_ENGLISH_FLAG_COMPLETION;
        } else if ((flags & KOTOMO_ENGLISH_FLAG_EXACT) == 0) {
            flags |= KOTOMO_ENGLISH_FLAG_CORRECTION;
        }
        if (text.find(' ') != std::string::npos ||
                (out_spaces[idx] != NOT_AN_INDEX && out_spaces[idx] > 0)) {
            flags |= KOTOMO_ENGLISH_FLAG_SPLIT;
        }
        if ((type & latinime::Dictionary::KIND_FLAG_APPROPRIATE_FOR_AUTOCORRECTION) != 0) {
            flags |= KOTOMO_ENGLISH_FLAG_AUTOCORRECT;
        }
        sink(context, text.data(), text.size(), static_cast<int32_t>(out_scores[idx]), flags);
    }
}

} // namespace kotomo::english

extern "C" const KotomoEnglishApi *KotomoEnglishGetApi(void) { return &kotomo::english::kApi; }
