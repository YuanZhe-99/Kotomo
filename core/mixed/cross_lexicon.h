// The cross-language lexicon at run time (PLAN.md §5.9): the compiled, read-only file the build
// makes from lexicon/CrossLexicon.java's two tables (cross_lexicon_build.h), mapped into memory
// and searched by key. The format is described in doc/en-us/lexicon-format.md.

#ifndef KOTOMO_CORE_MIXED_CROSS_LEXICON_H_
#define KOTOMO_CORE_MIXED_CROSS_LEXICON_H_

#include <cstddef>
#include <cstdint>
#include <memory>
#include <string>
#include <string_view>
#include <vector>

namespace kotomo::mixed {

/// Names the version of the compiled format; a reader refuses any other.
inline constexpr uint32_t kLexiconVersion = 2;

/// Names what kind of mapping an entry is (the generator's `class` column for English keys).
enum class CrossClass : uint8_t {
  kPinyin = 0,           // pinyin → Japanese: a kanji word under its Chinese reading
  kSemantic = 1,         // English → Japanese: a word that means the same (`school` → 学校)
  kLoanword = 2,         // English → Japanese: the katakana loanword (`coffee` → コーヒー)
  kTransliteration = 3,  // English → Japanese: a made-up katakana spelling, no dictionary word
};

/// Coarse Japanese part-of-speech class preserved from Mozc's `id.def` (KOLX v2, T10-Q04).
enum class CrossPos : uint8_t {
  kCommonNoun = 0,    // 名詞,一般 / 代名詞 / 数 / 副詞可能 / 形容動詞語幹
  kSuruNoun = 1,      // 名詞,サ変接続 (`面接`, `在留`, `会議`)
  kPlace = 2,         // 名詞,固有名詞,地域 (`池袋`, `東京`, `新宿`)
  kPersonName = 3,    // 名詞,固有名詞,人名 (surname / given name)
  kProperOther = 4,   // 名詞,固有名詞,一般 / 組織
  kContentOther = 5,  // 自立動詞・形容詞基本形・副詞・連体詞・接続詞・感動詞
  kDependent = 6,     // 接尾 / 接頭 / 非自立 / 助詞 / 助動詞 / 記号 / 活用途中
};

/// Bit flags stored in each KOLX v2 entry's high nibble of `deriv_flags`.
enum CrossFlag : uint8_t {
  kCrossInSentence = 1 << 0,      // eligible inside an unspaced mixed sentence without delimiters
  kCrossInMozc = 1 << 1,          // backed by a Mozc dictionary entry (not synthetic NO_MOZC_COST)
  kCrossJmdictCommon = 1 << 2,    // JMdict priority-marked common word/form (En→Ja)
  kCrossNonEnglishLoan = 1 << 3,  // katakana loanword from a non-English language source (En→Ja)
};

/// Holds one cross-language entry: a Japanese word under the key it can be typed by, together
/// with its KOLX v2 base Mozc cost and structured quality attributes (PLAN.md §9.12, T10-Q04).
struct CrossEntry {
  std::string_view surface;  // the Japanese word
  std::string_view reading;  // its hiragana reading
  int32_t cost = 0;          // total rank cost (base Mozc cost + derivation/sense penalties)
  int32_t base_cost = 0;     // pure Mozc word cost before derivation penalties (9000 if absent)
  uint8_t syllables = 0;     // pinyin → Japanese only: the syllables of the key
  CrossClass kind = CrossClass::kPinyin;
  CrossPos pos = CrossPos::kCommonNoun;  // Mozc POS class (0–6)
  uint8_t common_tier = 1;               // 0 = very common … 3 = rare/archaic
  uint8_t deriv_tier = 0;                // 0 = exact/primary … 3 = polyphone/weak/translit
  uint8_t flags = 0;                     // CrossFlag bitmask (0–15)
};

/// The two tables of one compiled lexicon, keys sorted, entries of a key cheapest first.
///
/// Notes: a lookup is a binary search over the keys, never a scan, and touches only the pages it
/// reads; nothing is parsed or copied at start. The file comes from disk, so the header is
/// checked when it is opened and every offset when it is followed: a damaged file finds nothing
/// rather than reading outside the map. The part-of-speech ids of the generator's tables are not
/// in the file: Mozc's glue looks the ids of a pinned word up by reading and surface itself.
class CrossLexicon {
 public:
  /// Maps a compiled lexicon read-only.
  /// Inputs: the file holding it at byte `offset` for `length` bytes (the rest of the file when
  ///   `length` is 0), so an uncompressed APK asset is read in place.
  /// Returns: nullptr when the file cannot be mapped or its header is not a lexicon of this
  ///   version whose sizes add up to `length`.
  static std::unique_ptr<CrossLexicon> Map(const std::string& path, uint64_t offset = 0,
                                           uint64_t length = 0);

  /// Wraps compiled bytes held in memory (CompileLexicon's output), for tests and host tools.
  /// Returns: nullptr for a header that fails the same checks as Map.
  static std::unique_ptr<CrossLexicon> FromBytes(std::string bytes);

  /// Returns: an empty lexicon, for a build without the compiled file: nothing is ever found.
  static std::unique_ptr<CrossLexicon> Empty();

  ~CrossLexicon();
  CrossLexicon(const CrossLexicon&) = delete;
  CrossLexicon& operator=(const CrossLexicon&) = delete;

  /// Finds the pinyin → Japanese entries whose key is `pinyin`, cheapest first.
  /// Side effects: replaces the content of `out`; the views point into the lexicon.
  void PinyinJa(std::string_view pinyin, std::vector<CrossEntry>* out) const {
    Find(0, pinyin_keys_, pinyin, out);
  }

  /// Finds the English → Japanese entries whose key is `word`, cheapest first.
  /// Side effects: replaces the content of `out`; the views point into the lexicon.
  void EnJa(std::string_view word, std::vector<CrossEntry>* out) const {
    Find(pinyin_keys_ + 1, english_keys_, word, out);
  }

  /// Returns: the length of the longest key, so a proposer knows how far a span can reach.
  size_t longest_key() const { return longest_key_; }

  /// Returns: the number of entries in both tables.
  size_t size() const { return entries_; }

 private:
  CrossLexicon() = default;
  bool Open(const uint8_t* data, size_t size);
  void Find(size_t first_key, size_t keys, std::string_view key,
            std::vector<CrossEntry>* out) const;
  bool String(uint32_t offset, std::string_view* text) const;

  std::string bytes_;            // FromBytes: the owner of the data
  void* map_ = nullptr;          // Map: the mapping, page-aligned
  size_t map_size_ = 0;
  const uint8_t* keys_ = nullptr;     // both key tables, the pinyin one first
  const uint8_t* records_ = nullptr;  // the entries
  const char* strings_ = nullptr;
  size_t pinyin_keys_ = 0, english_keys_ = 0, entries_ = 0, strings_size_ = 0, longest_key_ = 0;
};

}  // namespace kotomo::mixed

#endif  // KOTOMO_CORE_MIXED_CROSS_LEXICON_H_
