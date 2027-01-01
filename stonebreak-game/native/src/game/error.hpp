// How the library fails and what it says about it.
#pragma once

#include <stdexcept>
#include <string>

namespace stonebreak {

// Something a caller or a file got wrong; its text is for whoever reads the log.
class Error : public std::runtime_error {
public:
    using std::runtime_error::runtime_error;
};

namespace log {

void write(int level, const std::string& text);
void debug(const std::string& text);
void info(const std::string& text);
void warn(const std::string& text);
void error(const std::string& text);

}  // namespace log

}  // namespace stonebreak
