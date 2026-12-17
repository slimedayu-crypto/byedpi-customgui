// Keep blocking Android DNS lookups off the proxy's single socket event loop.
// Only hostname CONNECT requests use this path. No private resolver or IP cache.
#include <errno.h>
#include <netdb.h>
#include <pthread.h>
#include <string.h>
#include <sys/socket.h>
#include <unistd.h>

#include "byedpi/proxy.h"
#include "byedpi/packets.h"

int connect_hook(struct poolhd *, struct eval *, const union sockaddr_u *, evcb_t);
struct eval *__real_add_event(struct poolhd *, evcb_t, int, int);

enum { WORKERS = 4, MAX_PENDING = 64 };

struct lookup {
    char host[256];
    uint16_t port;
    int family;
    int reply;
};

// A native proxy process serves exactly one engine. A job owns a separate
// socket endpoint and never refers to an event, a client fd or a freed pool.
static struct lookup queue[MAX_PENDING];
static int head, count, workers;
static pthread_mutex_t mutex = PTHREAD_MUTEX_INITIALIZER;
static pthread_cond_t ready = PTHREAD_COND_INITIALIZER;
static pthread_once_t started = PTHREAD_ONCE_INIT;

static void *resolve_jobs(void *unused) {
    (void)unused;
    for (;;) {
        pthread_mutex_lock(&mutex);
        while (!count) pthread_cond_wait(&ready, &mutex);
        struct lookup job = queue[head];
        head = (head + 1) % MAX_PENDING;
        --count;
        pthread_mutex_unlock(&mutex);

        // A closed reader means the request was cancelled while queued.
        char byte;
        if (recv(job.reply, &byte, 1, MSG_PEEK | MSG_DONTWAIT) != 0) {
            struct addrinfo hints = { .ai_family = job.family, .ai_socktype = SOCK_STREAM,
                                      .ai_flags = AI_ADDRCONFIG };
            struct addrinfo *addresses = NULL;
            union sockaddr_u dst = {0};
            // Uses the same --wrap=getaddrinfo IPv4 preference as upstream.
            if (!getaddrinfo(job.host, NULL, &hints, &addresses) && addresses) {
                if ((addresses->ai_family == AF_INET || addresses->ai_family == AF_INET6) &&
                    (size_t)addresses->ai_addrlen <= sizeof(dst)) {
                    memcpy(&dst, addresses->ai_addr, addresses->ai_addrlen);
                    dst.in.sin_port = job.port;
                }
                freeaddrinfo(addresses);
            }
            send(job.reply, &dst, sizeof(dst), MSG_NOSIGNAL);
        }
        close(job.reply);
    }
    return NULL;
}

static void start_workers(void) {
    for (int i = 0; i < WORKERS; ++i) {
        pthread_t thread;
        if (pthread_create(&thread, NULL, resolve_jobs, NULL) != 0) break;
        pthread_detach(thread);
        ++workers;
    }
}

static int finish_lookup(struct poolhd *pool, struct eval *event, int type) {
    (void)type;
    struct eval *client = event->pair;
    union sockaddr_u dst;
    ssize_t n = recv(event->fd, &dst, sizeof(dst), 0);
    // Release the temporary event before connect_hook allocates the upstream
    // socket. Keep event ownership and connection callbacks on the proxy thread.
    event->pair = NULL;
    client->pair = NULL;
    del_event(pool, event);
    if (n != sizeof(dst) || !dst.sa.sa_family || mod_etype(pool, client, POLLIN) ||
        connect_hook(pool, client, &dst, on_connect)) {
        resp_error(client->fd, EHOSTUNREACH, client->flag);
        del_event(pool, client);
    }
    // The event slot may already refer to a new fd. Never let the caller delete it.
    return 0;
}

// TCP may deliver even the three-byte greeting across multiple reads. Leave
// partial frames in the socket so the existing parser receives the whole frame.
// SO_RCVLOWAT keeps level-triggered epoll asleep until more bytes arrive.
enum { HEADER_LIMIT = 16384, FRAME_TIMEOUT_MS = 10000 };

static int frame_size(const char *buf, int n, int flag) {
    if ((params.mode & MODE_SOCKS5) && buf[0] == S_VER5) {
        if (flag != FLAG_S5)
            return n < 2 ? 2 : 2 + (unsigned char)buf[1];
        if (n < 4) return 4;
        switch (buf[3]) {
            case S_ATP_I4: return S_SIZE_I4;
            case S_ATP_I6: return S_SIZE_I6;
            case S_ATP_ID: return n < 5 ? 5 : S_SIZE_ID + (unsigned char)buf[4];
            default: return -1;
        }
    }
    if ((params.mode & MODE_HTTP) && !memcmp(buf, "CONNECT ", n < 8 ? n : 8)) {
        const char *end = strstr(buf, "\r\n\r\n");
        if (end) return (int)(end - buf) + 4;
        end = strstr(buf, "\n\n");
        if (end) return (int)(end - buf) + 2;
        return n < HEADER_LIMIT ? n + 1 : -1;
    }
    return 0; // leave other protocols to upstream
}

static int queue_connect(struct poolhd *pool, struct eval *client, int type) {
    if (type == POLLTIMEOUT || (type & (POLLERR | POLLHUP | POLLRDHUP))) return -1;
    char buf[HEADER_LIMIT + 1];
    ssize_t n = recv(client->fd, buf, sizeof(buf) - 1, MSG_PEEK);
    if (n < 0 && (errno == EAGAIN || errno == EINTR)) return 0;
    if (n <= 0) return -1;
    buf[n] = 0;

    int required = frame_size(buf, (int)n, client->flag);
    if (required < 0) return -1;
    if (n < required) {
        if (setsockopt(client->fd, SOL_SOCKET, SO_RCVLOWAT, &required, sizeof(required))) return -1;
        if (!client->tv_ms) {
            set_timer(pool, client, FRAME_TIMEOUT_MS);
            return mod_etype(pool, client, POLLIN | POLLRDHUP);
        }
        return 0;
    }
    if (client->tv_ms) {
        int one = 1;
        remove_timer(pool, client);
        if (setsockopt(client->fd, SOL_SOCKET, SO_RCVLOWAT, &one, sizeof(one)) ||
            mod_etype(pool, client, POLLIN)) return -1;
    }
    if (!params.resolve || required < S_SIZE_MIN) return on_request(pool, client, type);

    struct lookup job = { .family = params.ipv6 ? AF_UNSPEC : AF_INET };
    int flag;
    size_t length = (size_t)required;
    if (client->flag == FLAG_S5 && buf[0] == S_VER5 && buf[1] == S_CMD_CONN && buf[3] == S_ATP_ID) {
        size_t size = (unsigned char)buf[4];
        if (size < 3 || memchr(buf + 5, 0, size)) return -1;
        memcpy(job.host, buf + 5, size);
        memcpy(&job.port, buf + length - 2, 2);
        flag = FLAG_S5;
    } else if ((params.mode & MODE_HTTP) && !memcmp(buf, "CONNECT ", 8)) {
        char *host = NULL;
        uint16_t port = 0;
        int size = parse_http(buf, length, &host, &port);
        if (size < 3 || size > 255) return -1;
        memcpy(job.host, host, size);
        job.port = htons(port);
        flag = FLAG_HTTP;
    } else {
        return on_request(pool, client, type);
    }

    pthread_once(&started, start_workers);
    if (!workers) return on_request(pool, client, type);
    int channel[2];
    if (socketpair(AF_UNIX, SOCK_SEQPACKET | SOCK_CLOEXEC | SOCK_NONBLOCK, 0, channel)) return -1;
    if (recv(client->fd, buf, length, 0) != (ssize_t)length ||
        mod_etype(pool, client, POLLRDHUP) != 0) {
        close(channel[0]);
        close(channel[1]);
        return -1;
    }
    struct eval *pending = __real_add_event(pool, finish_lookup, channel[0], POLLIN);
    if (!pending) {
        close(channel[0]);
        close(channel[1]);
        return -1;
    }
    client->flag = flag;
    client->cb = on_ignore;
    client->pair = pending;
    pending->pair = client;
    job.reply = channel[1];
    pthread_mutex_lock(&mutex);
    if (count == MAX_PENDING) {
        pthread_mutex_unlock(&mutex);
        close(job.reply);
        resp_error(client->fd, EAGAIN, flag);
        return -1; // del_event will close the paired reader too.
    }
    queue[(head + count++) % MAX_PENDING] = job;
    pthread_cond_signal(&ready);
    pthread_mutex_unlock(&mutex);
    return 0;
}

struct eval *__wrap_add_event(struct poolhd *pool, evcb_t cb, int fd, int type) {
    return __real_add_event(pool, cb == on_request ? queue_connect : cb, fd, type);
}
