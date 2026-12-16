// Linux test executable only. Block exactly one local lookup until the test
// signals that another connection has already transferred data.
#include <netdb.h>
#include <string.h>
#include <unistd.h>

#undef __real_getaddrinfo
int __real_getaddrinfo(const char *, const char *, const struct addrinfo *, struct addrinfo **);
int fixture_lookup(const char *node, const char *service, const struct addrinfo *hints,
                   struct addrinfo **addresses) {
    if (node && !strcmp(node, "held.test")) {
        char release;
        if (write(STDOUT_FILENO, "?", 1) != 1 || read(STDIN_FILENO, &release, 1) != 1)
            return EAI_FAIL;
        node = "localhost";
    }
    if (node && !strcmp(node, "missing.test")) return EAI_NONAME;
    return __real_getaddrinfo(node, service, hints, addresses);
}
