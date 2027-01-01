// The libraries of this process, by something that lies in them. A library of ours that needs another one is given the address of one function,
// and takes the rest from the same image: a second copy of it, loaded by name, would go unnoticed.
#pragma once

namespace stonebreak::image {

void* holding(const void* address);               // the library an address lies in, or NULL
void* symbol(void* library, const char* name);  // NULL when that library itself has none

}  // namespace stonebreak::image
