// Read-only memory-mapped reader for Kotomo's static collocation index (`collocations.kcol`,
// magic "KCOL" v1, built by `tool/BuildCollocations.java`, PLAN.md §9.11, T10-C01, T10-C04).
//
// Zero disk I/O and zero allocations on lookup: O(log P) binary search on the sorted prefix table,
// followed by a tiny linear scan (<= 16 entries) of that prefix's top collocations.

#ifndef KOTOMO_CORE_MIXED_COLLOCATIONS_H_
#define KOTOMO_CORE_MIXED_COLLOCATIONS_H_

#include <fcntl.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <unistd.h>

#include <algorithm>
#include <cstdint>
#include <cstring>
#include <memory>
#include <string>
#include <string_view>

namespace kotomo::mixed {

/// Maps `collocations.kcol` read-only and returns collocation weight (0..255) for `(prefix, next)`.
class Collocations {
 public:
  Collocations() = default;
  Collocations(const Collocations&) = delete;
  Collocations& operator=(const Collocations&) = delete;

  ~Collocations() {
    if (map_ != nullptr) munmap(map_, map_size_);
  }

  /// Opens a `KCOL` v1 file at `[offset, offset + length)` (length 0 = rest of file).
  /// Returns nullptr if missing, unreadable, or malformed.
  static std::unique_ptr<Collocations> Map(const std::string& path, uint64_t offset = 0,
                                           uint64_t length = 0) {
    const int fd = open(path.c_str(), O_RDONLY | O_CLOEXEC);
    if (fd < 0) return nullptr;
    struct stat info {};
    std::unique_ptr<Collocations> out;
    if (fstat(fd, &info) == 0 && offset <= static_cast<uint64_t>(info.st_size)) {
      const uint64_t rest = static_cast<uint64_t>(info.st_size) - offset;
      if (length == 0) length = rest;
      if (length <= rest && length >= kHeaderSize) {
        const uint64_t page = static_cast<uint64_t>(sysconf(_SC_PAGESIZE));
        const uint64_t aligned = offset & ~(page - 1);
        const uint64_t delta = offset - aligned;
        const size_t map_size = static_cast<size_t>(delta + length);
        void* mapped = mmap(nullptr, map_size, PROT_READ, MAP_PRIVATE, fd, static_cast<off_t>(aligned));
        if (mapped != MAP_FAILED) {
          auto inst = std::unique_ptr<Collocations>(new Collocations());
          inst->map_ = mapped;
          inst->map_size_ = map_size;
          if (inst->Open(static_cast<const uint8_t*>(mapped) + delta, static_cast<size_t>(length))) {
            out = std::move(inst);
          }
        }
      }
    }
    close(fd);
    return out;
  }

  /// Returns an empty index (all lookups return 0).
  static std::unique_ptr<Collocations> Empty() { return std::make_unique<Collocations>(); }

  /// Returns the number of prefix entries indexed.
  uint32_t size() const { return prefix_count_; }

  /// Looks up the collocation weight (1..255) for `next` immediately following `prefix`, or 0.
  /// Passing an empty `next` returns the strongest continuation in the requested language.
  /// Inputs: `lang_filter` `-1` for any language, `0` Chinese, `1` Japanese.
  uint8_t Lookup(std::string_view prefix, std::string_view next, int lang_filter = -1) const {
    if (prefix_count_ == 0 || prefix.empty()) return 0;
    uint32_t lo = 0, hi = prefix_count_;
    while (lo < hi) {
      const uint32_t mid = lo + (hi - lo) / 2;
      const uint8_t* rec = prefixes_ + static_cast<size_t>(mid) * kPrefixSize;
      const std::string_view key = Str(U32(rec), U16(rec + 4));
      const int cmp = key.compare(prefix);
      if (cmp < 0) lo = mid + 1;
      else if (cmp > 0) hi = mid;
      else {
        const uint16_t count = U16(rec + 6);
        const uint32_t first = U32(rec + 8);
        if (uint64_t{first} + count > entry_count_) return 0;
        for (uint16_t i = 0; i < count; ++i) {
          const uint8_t* er = entries_ + static_cast<size_t>(first + i) * kEntrySize;
          if (lang_filter >= 0 && er[7] != static_cast<uint8_t>(lang_filter)) continue;
          if (next.empty() || Str(U32(er), U16(er + 4)) == next) return er[6];
        }
        return 0;
      }
    }
    return 0;
  }

  /// Creates an index over an existing byte buffer (unit tests).
  static std::unique_ptr<Collocations> FromBytes(const std::string& bytes) {
    auto inst = std::unique_ptr<Collocations>(new Collocations());
    inst->owned_ = bytes;
    if (!inst->Open(reinterpret_cast<const uint8_t*>(inst->owned_.data()), inst->owned_.size())) {
      return nullptr;
    }
    return inst;
  }

 private:
  static constexpr size_t kHeaderSize = 20;
  static constexpr size_t kPrefixSize = 12;
  static constexpr size_t kEntrySize = 8;
  static constexpr uint16_t kVersion = 1;

  static uint32_t U32(const uint8_t* p) {
    return static_cast<uint32_t>(p[0]) | (static_cast<uint32_t>(p[1]) << 8) |
           (static_cast<uint32_t>(p[2]) << 16) | (static_cast<uint32_t>(p[3]) << 24);
  }
  static uint16_t U16(const uint8_t* p) {
    return static_cast<uint16_t>(p[0]) | (static_cast<uint16_t>(p[1]) << 8);
  }

  bool Open(const uint8_t* data, size_t size) {
    if (size < kHeaderSize || std::memcmp(data, "KCOL", 4) != 0 || U16(data + 4) != kVersion) {
      return false;
    }
    const uint32_t p_cnt = U32(data + 8);
    const uint32_t e_cnt = U32(data + 12);
    const uint32_t s_bytes = U32(data + 16);
    const uint64_t p_bytes = uint64_t{p_cnt} * kPrefixSize;
    const uint64_t e_bytes = uint64_t{e_cnt} * kEntrySize;
    if (kHeaderSize + p_bytes + e_bytes + s_bytes != size) return false;
    prefix_count_ = p_cnt;
    entry_count_ = e_cnt;
    strings_size_ = s_bytes;
    prefixes_ = data + kHeaderSize;
    entries_ = prefixes_ + p_bytes;
    strings_ = reinterpret_cast<const char*>(entries_ + e_bytes);
    return true;
  }

  std::string_view Str(uint32_t off, uint16_t len) const {
    if (uint64_t{off} + len > strings_size_) return {};
    return std::string_view(strings_ + off, len);
  }

  void* map_ = nullptr;
  size_t map_size_ = 0;
  std::string owned_;
  uint32_t prefix_count_ = 0;
  uint32_t entry_count_ = 0;
  uint32_t strings_size_ = 0;
  const uint8_t* prefixes_ = nullptr;
  const uint8_t* entries_ = nullptr;
  const char* strings_ = nullptr;
};

}  // namespace kotomo::mixed

#endif  // KOTOMO_CORE_MIXED_COLLOCATIONS_H_
