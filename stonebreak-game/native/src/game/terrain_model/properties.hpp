// The file format of java.util.Properties, which the setup's stamp is in.
#pragma once

#include <map>
#include <string>
#include <string_view>

namespace stonebreak::terrain::properties {

using Map = std::map<std::string, std::string>;

Map parse(std::string_view latin1);  // throws Error for a broken \u
std::string format(const Map& map, std::string_view comment);  // with the time, in the order of the names

}  // namespace stonebreak::terrain::properties
