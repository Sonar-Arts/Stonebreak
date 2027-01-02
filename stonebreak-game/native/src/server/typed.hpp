// Lines typed into the program, without waiting for them.
#pragma once

#include <string>

namespace stonebreak::program {

class Typed {
public:
    Typed();   // reads on a thread of its own, which goes with the program: nothing can wake it from a read
    bool next(std::string& line);  // false: nothing was typed
};

}  // namespace stonebreak::program
