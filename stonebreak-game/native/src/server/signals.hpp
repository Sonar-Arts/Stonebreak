// What the system tells a program: how it was started, and that it should end.
#pragma once

#include <filesystem>
#include <string>
#include <vector>

namespace stonebreak::program {

std::vector<std::string> arguments_of(int argc, char** argv);  // UTF-8, without the program's name
std::filesystem::path home_of(const char* name);               // the folder the program is in

// From now on Ctrl+C, a request to end, and on Windows a closed window or the end of the session only set asked_to_end. Again: takes them back from
// whoever took them meanwhile (.NET does).
void watch_signals();
bool asked_to_end();
// It is over, all of it saved: where the system waits for that before it ends the program, it need not any more.
void ended();

}  // namespace stonebreak::program
