#include "host_engines.h"

#include <algorithm>
#include <filesystem>
#include <system_error>
#include <unordered_map>

#include "english_engine.h"
#include "kotomo_rime_api.h"
#include "mozc_client.h"
#include "rime_bridge.h"

namespace kotomo::mixed::host {
namespace {

namespace rb = kotomo::rime_bridge;

/// The most syllables one prefix can spell; the schema's longest syllable has six letters.
constexpr size_t kMaxSpellings = 16;

/// The host's engines; see Engines for what each method answers. librime and the English
/// dictionary answer through the same code the device calls (kotomo_rime_api.h, english_engine.h).
class HostEngines : public Engines {
 public:
  HostEngines(std::unique_ptr<kotomo::english::Engine> english, std::unique_ptr<MozcClient> mozc)
      : english_(std::move(english)), mozc_(std::move(mozc)) {}

  ~HostEngines() override { rb::Shutdown(); }

  void Spellings(std::string_view letters, std::vector<Spelling>* out) override {
    KotomoRimeSpelling found[kMaxSpellings];
    const size_t count = rime_->spellings(letters.data(), letters.size(), found, kMaxSpellings);
    out->clear();
    for (size_t i = 0; i < count; ++i) {
      out->push_back({.length = found[i].length, .fuzzy = found[i].fuzzy != 0,
                      .partial = found[i].partial != 0});
    }
  }

  std::vector<ChineseWord> Chinese(std::string_view syllables, size_t limit) override {
    std::vector<ChineseWord> out;
    rime_->convert(
        syllables.data(), syllables.size(), limit, &out,
        [](void* context, const char* text, size_t size, int composed, int32_t weight_milli,
           uint8_t source) {
          const bool has_weight = weight_milli != KOTOMO_RIME_WEIGHT_UNKNOWN;
          static_cast<std::vector<ChineseWord>*>(context)->push_back(
              {.text = std::string(text, size),
               .composed = composed != 0,
               .weight_milli = has_weight ? weight_milli : 0,
               .has_weight = has_weight,
               .source = static_cast<ChineseSource>(source <= KOTOMO_RIME_SOURCE_COMPLETION
                                                        ? source
                                                        : KOTOMO_RIME_SOURCE_UNKNOWN)});
        });
    return out;
  }

  /// Notes: remembers every answer; the proposer asks about the same short spellings again and
  ///   again, and each question is a round trip to the service.
  std::string Hiragana(std::string_view romaji) override {
    const std::string key(romaji);
    const auto found = kana_.find(key);
    if (found != kana_.end()) return found->second;
    return kana_[key] = mozc_->Hiragana(key);
  }

  int32_t Known(std::string_view reading) override { return mozc_->Known(std::string(reading)); }

  std::optional<std::vector<JapaneseSegment>> Japanese(
      const std::vector<JapaneseSpan>& spans, bool /*incognito*/) override {
    return mozc_->Convert(spans);
  }

  std::vector<EnglishForm> English(std::string_view word) override {
    std::vector<EnglishForm> forms;
    kotomo::english::Lookup(
        english_->dictionary->getDictionaryStructurePolicy(), word, &forms,
        [](void* context, const char* text, size_t size, int probability, int sensitive) {
          static_cast<std::vector<EnglishForm>*>(context)->push_back(
              {.text = std::string(text, size), .probability = probability,
               .sensitive = sensitive != 0});
        });
    return forms;
  }

  int EnglishBigram(std::string_view prev, std::string_view word) override {
    return kotomo::english::Bigram(english_->dictionary->getDictionaryStructurePolicy(), prev,
                                   word);
  }

  std::vector<EnglishSuggestion> EnglishSuggest(std::string_view word, const int32_t* xs,
                                                const int32_t* ys, std::string_view prev,
                                                size_t limit) override {
    std::vector<EnglishSuggestion> out;
    kotomo::english::Suggest(
        english_.get(), word, xs, ys, prev, limit, &out,
        [](void* context, const char* text, size_t size, int32_t score, uint32_t flags) {
          static_cast<std::vector<EnglishSuggestion>*>(context)->push_back(
              {.text = std::string(text, size),
               .score = score,
               .exact = (flags & KOTOMO_ENGLISH_FLAG_EXACT) != 0,
               .correction = (flags & KOTOMO_ENGLISH_FLAG_CORRECTION) != 0,
               .completion = (flags & KOTOMO_ENGLISH_FLAG_COMPLETION) != 0,
               .split = (flags & KOTOMO_ENGLISH_FLAG_SPLIT) != 0,
               .autocorrect = (flags & KOTOMO_ENGLISH_FLAG_AUTOCORRECT) != 0});
        });
    return out;
  }

 private:
  const KotomoRimeApi* rime_ = KotomoRimeGetApi();
  std::unique_ptr<kotomo::english::Engine> english_;
  std::unique_ptr<MozcClient> mozc_;
  std::unordered_map<std::string, std::string> kana_;
};

}  // namespace

std::unique_ptr<Engines> Open(const Paths& paths, std::string* error) {
  if (!rb::Initialize(paths.rime_shared, paths.rime_user) || !rb::SetLearning(false)) {
    *error = "librime: no session on " + paths.rime_shared + " (run scripts/prebuild-rime.sh)";
    return nullptr;
  }
  rb::SetOption("zh_hans", true);
  auto english = kotomo::english::OpenHost(paths.english_dict.c_str());
  if (!english) {
    *error = "English: cannot read " + paths.english_dict + " (run java tool/BuildEnglishDict.java)";
    return nullptr;
  }
  auto mozc = MozcClient::Start(paths.mozc_service, paths.mozc_data, paths.mozc_profile);
  if (!mozc) {
    *error = "Mozc: cannot start " + paths.mozc_service + " (run scripts/build-mozc.sh --abi host)";
    return nullptr;
  }
  return std::make_unique<HostEngines>(std::move(english), std::move(mozc));
}

}  // namespace kotomo::mixed::host
