#include <errno.h>
#include <jni.h>
#include <netdb.h>
#include <pthread.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>

#include "byedpi/error.h"
#include "byedpi/params.h"
#include "main.h"

extern int server_fd;
static pthread_mutex_t proxy_mutex = PTHREAD_MUTEX_INITIALIZER;
static int proxy_started;
static int proxy_running;

int __wrap_daemon(__attribute__((unused)) int nochdir, __attribute__((unused)) int noclose) {
    LOG(LOG_S, "daemon mode is not supported in the native worker");
    errno = EPERM;
    return -1;
}

JNIEXPORT jint JNICALL
Java_io_github_romanvht_byedpi_core_ByeDpiProxy_jniStartProxy(JNIEnv *env, __attribute__((unused)) jobject thiz, jobjectArray args) {
    pthread_mutex_lock(&proxy_mutex);
    if (proxy_started) {
        pthread_mutex_unlock(&proxy_mutex);
        LOG(LOG_S, "proxy process already used");
        return -1;
    }
    proxy_started = 1;
    pthread_mutex_unlock(&proxy_mutex);

    int argc = (*env)->GetArrayLength(env, args);
    char **argv = calloc(argc + 1, sizeof(char *));
    int result = -1;
    if (!argv) {
        return result;
    }

    for (int i = 0; i < argc; i++) {
        jstring arg = (jstring) (*env)->GetObjectArrayElement(env, args, i);
        if (!arg) {
            goto cleanup;
        }

        const char *arg_str = (*env)->GetStringUTFChars(env, arg, NULL);
        if (arg_str) {
            argv[i] = strdup(arg_str);
            (*env)->ReleaseStringUTFChars(env, arg, arg_str);
        }
        (*env)->DeleteLocalRef(env, arg);
        if (!argv[i]) {
            goto cleanup;
        }
    }

    LOG(LOG_S, "starting proxy with %d args", argc);
    pthread_mutex_lock(&proxy_mutex);
    server_fd = -1;
    proxy_running = 1;
    pthread_mutex_unlock(&proxy_mutex);

    result = main(argc, argv);

    pthread_mutex_lock(&proxy_mutex);
    proxy_running = 0;
    pthread_mutex_unlock(&proxy_mutex);
    LOG(LOG_S, "proxy return code %d", result);

cleanup:
    for (int i = 0; i < argc; i++) free(argv[i]);
    free(argv);
    return result;
}

JNIEXPORT jint JNICALL
Java_io_github_romanvht_byedpi_core_ByeDpiProxy_jniStopProxy(__attribute__((unused)) JNIEnv *env, __attribute__((unused)) jobject thiz) {
    LOG(LOG_S, "send shutdown to proxy");
    pthread_mutex_lock(&proxy_mutex);
    int result = proxy_running && server_fd >= 0 ? shutdown(server_fd, SHUT_RDWR) : -1;
    pthread_mutex_unlock(&proxy_mutex);
    return result;
}

// The upstream resolver consumes just the first address. Prefer IPv4 when a
// hostname has both families, keeping IPv6-only names, literals and explicit
// IPv6 source bindings intact. No extra lookup or blocking connection probe.
int __real_getaddrinfo(const char *, const char *, const struct addrinfo *, struct addrinfo **);
int __wrap_getaddrinfo(const char *node, const char *service, const struct addrinfo *hints,
                       struct addrinfo **result) {
    int rc = __real_getaddrinfo(node, service, hints, result);
    if (rc || !hints || hints->ai_family != AF_UNSPEC || hints->ai_flags != AI_ADDRCONFIG ||
        !*result || (*result)->ai_family != AF_INET6 ||
        !IN6_IS_ADDR_UNSPECIFIED(&params.baddr.in6.sin6_addr)) return rc;

    // Relink complete nodes, retaining the whole list for freeaddrinfo().
    for (struct addrinfo **link = &(*result)->ai_next; *link; link = &(*link)->ai_next) {
        struct addrinfo *entry = *link;
        if (entry->ai_family != AF_INET) continue;
        *link = entry->ai_next;
        entry->ai_next = *result;
        *result = entry;
        break;
    }
    return rc;
}

// Check the actual bound socket as well as Kotlin's parsed command. This keeps
// abbreviated or grouped CLI options from exposing an unauthenticated listener.
#include <netinet/in.h>
int __real_listen(int fd, int backlog);
int __wrap_listen(int fd, int backlog) {
    struct sockaddr_storage address;
    socklen_t length = sizeof(address);
    if (getsockname(fd, (struct sockaddr *)&address, &length) != 0) return -1;
    if ((address.ss_family == AF_INET &&
         ((struct sockaddr_in *)&address)->sin_addr.s_addr == htonl(INADDR_LOOPBACK)) ||
        (address.ss_family == AF_INET6 &&
         IN6_IS_ADDR_LOOPBACK(&((struct sockaddr_in6 *)&address)->sin6_addr))) {
        // A burst of parallel app connections can exceed the original queue of ten.
        return __real_listen(fd, backlog < 128 ? 128 : backlog);
    }
    errno = EACCES;
    return -1;
}
