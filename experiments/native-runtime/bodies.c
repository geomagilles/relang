#include "librelang.h"
#include <dlfcn.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

#define CHECK(expr)                                                                                          \
    do {                                                                                                     \
        if (!(expr)) {                                                                                       \
            fprintf(stderr, "check failed at line %d: %s\n", __LINE__, #expr);                               \
            exit(1);                                                                                         \
        }                                                                                                    \
    } while (0)
#define MIB (1024 * 1024)
#define CAP (2 * MIB)
typedef long long Handle;
typedef struct {
    char op[37], data[CAP];
    int len;
} Wait;
typedef struct {
    int size, cycle, before, after;
    const char *test;
    uint64_t ns;
    long long part[6];
} Row;

static graal_isolatethread_t *thread;
static __typeof__(&relang_load) load;
static __typeof__(&relang_unload) unload;
static __typeof__(&relang_step_long) step;
static __typeof__(&relang_step_bytes) bytes;
static long long (*phase)(graal_isolatethread_t *, int);
static Wait a, b;
static Row rows[100000];
static int count, run, body_size, cycle;
static char body[MIB];
static Handle retain, consume;

static inline uint64_t now(void) { return clock_gettime_nsec_np(CLOCK_UPTIME_RAW); }

static Handle program(const char *file) {
    char module[8192];
    FILE *f = fopen(file, "rb");
    CHECK(f);
    int n = (int)fread(module, 1, sizeof module, f);
    CHECK(n > 0 && feof(f) && !fclose(f));
    Handle h = load(thread, module, n);
    CHECK(h > 0);
    return h;
}

static void start(Handle h) {
    int n = step(thread, h, NULL, 0, NULL, 0, a.data, CAP);
    CHECK(n > 37 && n <= CAP && a.data[0] == 1);
    a.len = n - 37;
    memcpy(a.op, a.data + 1, 36);
    a.op[36] = 0;
}

static void advance(Handle h, Wait *in, Wait *out, const char *test, int raw, int kept) {
    CHECK(in != out);
    char *snapshot = in->data + 37;
    uint64_t t = now();
    int n = raw ? bytes(thread, h, snapshot, in->len, in->op, body, body_size, out->data, CAP)
                : step(thread, h, snapshot, in->len, in->op, 1, out->data, CAP);
    uint64_t ns = now() - t;
    CHECK(n > 37 && n <= CAP && out->data[0] == 1);
    memcpy(out->op, out->data + 1, 36);
    out->op[36] = 0;
    out->len = n - 37;
    CHECK(strcmp(out->op, in->op) != 0);
    int payload = kept ? body_size : 0;
    CHECK(out->len > payload && out->len < payload + 512);
    if (cycle >= 0) {
        CHECK(count < (int)(sizeof rows / sizeof rows[0]));
        Row *r = rows + count++;
        *r = (Row){body_size, cycle, in->len, out->len, test, ns, {0}};
        if (phase)
            for (int j = 0; j < 6; j++)
                r->part[j] = phase(thread, j);
    }
    // Outside timed calls. Match every byte during the final warmup cycle.
    if (cycle == -1 && kept && body_size > 0) {
        CHECK(memmem(out->data + 37, out->len, body, body_size));
    }
}

static void finish(Handle h, Wait *in, Wait *out) {
    int n = step(thread, h, in->data + 37, in->len, in->op, 1, out->data, CAP);
    CHECK(n == 9 && out->data[0] == 0);
    uint64_t value = 0;
    for (int i = 1; i <= 8; i++)
        value = value * 256 + (unsigned char)out->data[i];
    CHECK(value == (uint64_t)body_size);
}

static void keep_body(void) {
    start(retain);
    advance(retain, &a, &b, "receive", 1, 1);
    advance(retain, &b, &a, "carry", 0, 1);
    advance(retain, &a, &b, "release", 0, 0);
    advance(retain, &b, &a, "after", 0, 0);
    finish(retain, &a, &b);
}

static void use_body(void) {
    start(consume);
    advance(consume, &a, &b, "consume", 1, 0);
    finish(consume, &b, &a);
}

static void cases(int size, int warmup, int samples) {
    body_size = size;
    for (cycle = -warmup; cycle < samples; cycle++) {
        if ((cycle + run) % 2) {
            keep_body();
            use_body();
        } else {
            use_body();
            keep_body();
        }
    }
}

int main(int argc, char **argv) {
    CHECK(argc == 4);
    int profile = !strcmp(argv[1], "profile");
    CHECK(profile || !strcmp(argv[1], "native"));
    run = atoi(argv[2]);
    void *lib = dlopen(profile ? "./libprofile.dylib" : "./runtime/librelang.dylib", RTLD_NOW | RTLD_LOCAL);
    if (!lib) {
        fprintf(stderr, "%s\n", dlerror());
        return 2;
    }
    __typeof__(&graal_create_isolate) create = dlsym(lib, "graal_create_isolate");
    __typeof__(&graal_tear_down_isolate) close_isolate = dlsym(lib, "graal_tear_down_isolate");
    __typeof__(&relang_abi_version) abi = dlsym(lib, "relang_abi_version");
    load = dlsym(lib, "relang_load");
    unload = dlsym(lib, "relang_unload");
    step = dlsym(lib, "relang_step_long");
    bytes = dlsym(lib, "relang_step_bytes");
    if (profile)
        phase = dlsym(lib, "relang_phase");
    CHECK(load && unload && step && bytes && create && close_isolate && (!profile || phase));
    graal_isolate_t *isolate = NULL;
    CHECK(create(NULL, &isolate, &thread) == 0);
    CHECK(abi && abi(thread) == 2);
    __typeof__(&relang_variant) variant = dlsym(lib, "relang_variant");
    CHECK(variant && variant(thread) == (profile ? 2 : !strcmp(argv[3], "bulk")));
    retain = program("runtime/retain.rbc");
    consume = program("runtime/consume.rbc");
    uint32_t seed = 1234567;
    for (int i = 0; i < MIB; i++) {
        seed = 1664525u * seed + 1013904223u;
        body[i] = (char)(seed >> 24);
    }
    start(retain);
    CHECK(bytes(thread, retain, a.data + 37, a.len, a.op, NULL, 1, b.data, CAP) == -4);
    CHECK(bytes(thread, retain, a.data + 37, a.len, "wrong", body, 1, b.data, CAP) == -3);
    CHECK(bytes(thread, retain, a.data + 37, a.len, a.op, body, MIB, b.data, 65536) == -5);
    int sizes[] = {0, 1024, 10240, 102400, MIB};
    int repeats[] = {5000, 5000, 3000, 1000, 300};
    cases(1024, 1500, 0);
    for (int j = 0; j < 5; j++) {
        int i = (j + run - 1) % 5;
        int n = (profile ? repeats[i] / 2 : repeats[i]);
        cases(sizes[i], n / 10, n);
    }
    CHECK(!unload(thread, retain) && !unload(thread, consume));
    CHECK(!close_isolate(thread));
    for (int i = 0; i < count; i++) {
        Row *r = rows + i;
        printf("%d,%s,%d,%d,%s,%d,%d,%llu", run, argv[1], r->size, r->cycle, r->test, r->before, r->after,
               (unsigned long long)r->ns);
        for (int k = 0; k < 6; k++)
            printf(",%lld", r->part[k]);
        putchar('\n');
    }
}
