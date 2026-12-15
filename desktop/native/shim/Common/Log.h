#pragma once
// Windows stand-in for the phone build's logging (app/src/main/cpp/shim): messages are dropped.
namespace Log { enum { ME = 0 }; }
#define DEBUG_LOG(cat, ...) ((void)0)
#define INFO_LOG(cat, ...) ((void)0)
#define WARN_LOG(cat, ...) ((void)0)
#define ERROR_LOG(cat, ...) ((void)0)
