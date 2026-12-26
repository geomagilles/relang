#include "librelang_dynamic.h"
#include <arpa/inet.h>
#include <dlfcn.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

#define CHECK(test) do { if (!(test)) { fprintf(stderr, "Failed line %d: %s\n", __LINE__, #test); exit(1); } } while (0)

typedef struct { int size; char *bytes; } Blob;
typedef struct { Blob request, response; } Call;

static graal_isolatethread_t *thread;
static relang_load_fn_t load;
static relang_unload_fn_t unload;
static relang_step_fn_t step;
static char output[2 * 1024 * 1024];

static long long now(void) {
    struct timespec t;
    CHECK(clock_gettime(CLOCK_MONOTONIC_RAW, &t) == 0);
    return t.tv_sec * 1000000000LL + t.tv_nsec;
}

static int number(FILE *file) {
    uint32_t n;
    CHECK(fread(&n, sizeof n, 1, file) == 1);
    CHECK(ntohl(n) > 0 && ntohl(n) <= sizeof output);
    return (int)ntohl(n);
}

static Blob read_blob(FILE *file) {
    int size = number(file);
    char *bytes = malloc(size);
    CHECK(bytes && fread(bytes, size, 1, file) == 1);
    return (Blob){size, bytes};
}

static long long invoke(long long handle, Call call) {
    long long t = now();
    int n = step(thread, handle, call.request.bytes, call.request.size, output, sizeof output);
    long long elapsed = now() - t;
    CHECK(n == call.response.size && !memcmp(output, call.response.bytes, n));
    return elapsed;
}

static void measure(const char *key, int first) {
    FILE *file = fopen(key, "rb");
    CHECK(file);
    Blob module = read_blob(file);
    int count = number(file);
    Call *calls = calloc(count, sizeof(Call));
    CHECK(calls);
    for (int i = 0; i < count; i++) {
        calls[i].request = read_blob(file);
        calls[i].response = read_blob(file);
    }
    CHECK(!fclose(file));
    long long t = now();
    long long handle = load(thread, module.bytes, module.size);
    long long elapsed = now() - t;
    CHECK(handle > 0);
    if (first) {
        printf("load,0,0,%lld\n", elapsed);
        printf("execute,0,0,%lld\n", invoke(handle, calls[0]));
        for (int i = 0; i < 40; i++) {
            t = now();
            long long copy = load(thread, module.bytes, module.size);
            elapsed = now() - t;
            CHECK(copy > 0 && unload(thread, copy) == 0);
            printf("reload,%d,0,%lld\n", i, elapsed);
        }
    }
    int samples = first ? 1 : 40;
    long long *times = calloc(count * samples, sizeof(long long));
    CHECK(times);
    for (int cycle = first ? -1 : -10; cycle < samples; cycle++) {
        for (int i = 0; i < count; i++) {
            elapsed = invoke(handle, calls[i]);
            if (cycle >= 0) times[cycle * count + i] = elapsed;
        }
    }
    for (int i = 0; i < count * samples; i++)
        printf("%s,%d,%d,%lld\n", key, i / count, i % count, times[i]);
    CHECK(unload(thread, handle) == 0);
    for (int i = 0; i < count; i++) {
        free(calls[i].request.bytes);
        free(calls[i].response.bytes);
    }
    free(times);
    free(calls);
    free(module.bytes);
}

int main(int argc, char **argv) {
    CHECK(argc >= 3);
    long long t = now();
    void *lib = dlopen(argv[1], RTLD_NOW | RTLD_LOCAL);
    long long elapsed = now() - t;
    CHECK(lib);
    printf("library,0,0,%lld\n", elapsed);
    graal_create_isolate_fn_t create = dlsym(lib, "graal_create_isolate");
    graal_tear_down_isolate_fn_t close_isolate = dlsym(lib, "graal_tear_down_isolate");
    relang_abi_version_fn_t abi = dlsym(lib, "relang_abi_version");
    load = dlsym(lib, "relang_load");
    unload = dlsym(lib, "relang_unload");
    step = dlsym(lib, "relang_step");
    CHECK(create && close_isolate && abi && load && unload && step);
    graal_isolate_t *isolate;
    t = now();
    int rc = create(NULL, &isolate, &thread);
    elapsed = now() - t;
    CHECK(!rc && abi(thread) == 1);
    printf("isolate,0,0,%lld\n", elapsed);
    for (int i = 2; i < argc; i++) measure(argv[i], i == 2);
    CHECK(!close_isolate(thread));
    CHECK(!dlclose(lib));
    return 0;
}
