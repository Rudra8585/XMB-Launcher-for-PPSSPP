#pragma once
// Windows stand-in for the phone build's aligned allocation.
#include <malloc.h>
inline void *AllocateAlignedMemory(size_t size, size_t alignment) { return _aligned_malloc(size, alignment); }
inline void FreeAlignedMemory(void *p) { _aligned_free(p); }
