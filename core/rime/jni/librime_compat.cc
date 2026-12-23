// Provides the missing out-of-line C++17 definition for librime 1.19.0's
// `rime::Code::kIndexCodeMaxLength`, which `dict_compiler.cc` ODR-uses via
// `std::min<size_t>` in unoptimized (-O0) Android debug builds (NDK 30 / lld).
// Remove once upstream declares it `inline constexpr` or defines it in vocabulary.cc.

#include <rime/dict/vocabulary.h>

namespace rime {
const size_t Code::kIndexCodeMaxLength;
}  // namespace rime
