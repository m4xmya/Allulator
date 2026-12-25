#pragma once

struct base64_decodestate {};
inline void base64_init_decodestate(base64_decodestate *) {}
inline int base64_decode_block(const char *, int, char *, base64_decodestate *) { return 0; }
