#ifndef AXONORY_SECRANDOM_H
#define AXONORY_SECRANDOM_H

#include <stddef.h>

typedef const struct OpaqueSecRandomRef *SecRandomRef;
extern const SecRandomRef kSecRandomDefault;
int SecRandomCopyBytes(SecRandomRef rnd, size_t count, void *bytes);

#endif
