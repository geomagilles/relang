/*
 * Standalone ABI smoke test. Run in an empty working directory with
 *   runner /absolute/path/to/fixtures expected-runtime-version
 * RunnerFixtures prepares the protobuf examples at build time.
 */
#include <librelang.h>
#include <dirent.h>
#include <errno.h>
#include <pthread.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

#define CHECK(test) do { if (!(test)) { \
    fprintf(stderr, "%s:%d: %s failed\n", __FILE__, __LINE__, #test); \
    exit(EXIT_FAILURE); \
} } while (0)

typedef graal_isolatethread_t Thread;
typedef long long Handle;
typedef struct { char *bytes; int length; } Buffer;

static Buffer read_file(const char *dir, const char *name) {
    char path[4096];
    int n = snprintf(path, sizeof path, "%s/%s", dir, name);
    CHECK(n > 0 && (size_t)n < sizeof path);
    FILE *file = fopen(path, "rb");
    CHECK(file && fseek(file, 0, SEEK_END) == 0);
    long length = ftell(file);
    CHECK(length > 0 && length <= 16 * 1024 * 1024);
    rewind(file);
    char *bytes = malloc((size_t)length + 1);
    CHECK(bytes && fread(bytes, 1, (size_t)length, file) == (size_t)length);
    CHECK(fclose(file) == 0);
    bytes[length] = 0;
    return (Buffer){bytes, (int)length};
}

static void unchanged(const char *path, Buffer before) {
    Buffer after = read_file(".", path);
    CHECK(before.length == after.length && !memcmp(before.bytes, after.bytes, before.length));
    free(after.bytes);
    free(before.bytes);
}

static void empty_directory(void) {
    DIR *dir = opendir(".");
    CHECK(dir);
    errno = 0;
    struct dirent *entry;
    while ((entry = readdir(dir))) {
        CHECK(!strcmp(entry->d_name, ".") || !strcmp(entry->d_name, ".."));
    }
    CHECK(errno == 0 && closedir(dir) == 0);
}

static void check_identity(Thread *thread, const char *version, Buffer semantics) {
    CHECK(relang_abi_version(thread) == 3);
    CHECK(relang_runner_abi_version(thread) == 3);
    char text[256];
    int n = relang_runtime_version(thread, text, sizeof text);
    CHECK(n > 0 && (size_t)n <= sizeof text && (size_t)n == strlen(version));
    CHECK(!memcmp(text, version, n));
    n = relang_runtime_semantics(thread, text, sizeof text);
    CHECK(n == semantics.length && (size_t)n <= sizeof text && !memcmp(text, semantics.bytes, n));
}

/* One call per event. Each input carries the JVM state already checked against
 * the previous native response. Re-load after the first reply to test restore. */
static Handle queued(Thread *thread, Handle module, Buffer artifact, const char *dir, int order) {
    for (int step = 0; step < 4; step++) {
        char name[64];
        snprintf(name, sizeof name, "%d-%d.input", order, step);
        Buffer input = read_file(dir, name);
        snprintf(name, sizeof name, "%d-%d.output", order, step);
        Buffer expected = read_file(dir, name);
        snprintf(name, sizeof name, "%d-%d.state", order, step);
        Buffer state = read_file(dir, name);
        char *output = malloc(expected.length);
        CHECK(output);
        CHECK(input.length > 8 && !memcmp(input.bytes, "RLS3", 4));
        CHECK(expected.length > 8 && !memcmp(expected.bytes, "RLS3", 4));
        memset(output, '#', expected.length);
        int size = relang_step(thread, module, input.bytes, input.length, output, expected.length - 1);
        CHECK(size == expected.length);
        CHECK(relang_step_result(thread, module, NULL, 0) == size);
        CHECK(relang_step_result(thread, module, output, size - 1) == size);
        for (int i = 0; i < size; i++) CHECK(output[i] == '#');
        CHECK(relang_step_result(thread, module, output, size) == size);
        CHECK(!memcmp(output, expected.bytes, size));
        CHECK(relang_validate(thread, module, state.bytes, state.length) == 0);
        memset(output, 0, size);
        CHECK(relang_step_result(thread, module, output, size) == size);
        CHECK(!memcmp(output, expected.bytes, size));
        /* Reject both an unframed protobuf and a truncated frame. Clear the stale response. */
        CHECK(relang_step(thread, module, input.bytes + 8, input.length - 8, NULL, 0) == -2);
        CHECK(relang_step_result(thread, module, NULL, 0) == 0);
        CHECK(relang_step(thread, module, input.bytes, input.length - 1, NULL, 0) == -2);
        if (step == 1) {
            CHECK(relang_unload(thread, module) == 0);
            CHECK(relang_step_result(thread, module, NULL, 0) == -1);
            Handle replacement = relang_load(thread, artifact.bytes, artifact.length);
            CHECK(replacement > 0 && replacement != module);
            module = replacement;
        }
        CHECK(relang_validate(thread, module, state.bytes, state.length) == 0);
        free(input.bytes);
        free(expected.bytes);
        free(state.bytes);
        free(output);
    }
    return module;
}

/* This fixture uses only trusted ASCII literals and the verified build ID.
 * Applications should encode arbitrary paths and source text with a JSON writer. */
static Handle open_runner(Thread *thread, int abi, const char *semantics, const char *path,
                          const char *bindings, const char *source) {
    char json[1024];
    int n = snprintf(json, sizeof json,
                     "{\"abi\":%d,\"semantics\":\"%s\",\"source\":\"%s\",\"bindings\":\"%s\",\"path\":\"%s\","
                     "\"integerProfile\":{\"accountingVersion\":1,\"magnitudeBits\":\"1048576\","
                     "\"numericInputBytes\":\"1048576\",\"snapshotBytes\":\"16777216\"}}",
                     abi, semantics, source, bindings, path);
    CHECK(n > 0 && (size_t)n < sizeof json);
    return relang_runner_open(thread, json, n);
}

static int call(Thread *thread, Handle runner, char *request) {
    return relang_runner_call(thread, runner, request, (int)strlen(request));
}

static int read_response(Thread *thread, Handle runner, char *output, int capacity) {
    return runner == 0 ? relang_runner_last_error(thread, output, capacity)
                       : relang_runner_result(thread, runner, output, capacity);
}

/* Read a result (or the thread diagnostic for handle zero) without repeating
 * the operation. Neither a short read nor a full read writes a trailing NUL. */
static char *response(Thread *thread, Handle runner) {
    int n = read_response(thread, runner, NULL, 0);
    CHECK(n > 0 && n <= 16 * 1024 * 1024);
    char *first = malloc((size_t)n + 1);
    char *again = malloc((size_t)n + 1);
    CHECK(first && again);
    memset(first, '#', (size_t)n + 1);
    memset(again, '#', (size_t)n + 1);
    CHECK(read_response(thread, runner, first, n - 1) == n);
    CHECK(!memcmp(first, again, (size_t)n + 1));
    CHECK(read_response(thread, runner, first, n) == n);
    CHECK(read_response(thread, runner, again, n + 1) == n);
    CHECK(first[n] == '#' && !memcmp(first, again, (size_t)n + 1));
    CHECK(!memchr(first, 0, n));
    free(again);
    first[n] = 0;
    return first;
}

typedef struct {
    graal_isolate_t *isolate;
    Handle runner;
    Handle module;
    const char *semantics;
} ThreadProbe;

static void *wrong_thread(void *argument) {
    ThreadProbe *probe = argument;
    Thread *thread = NULL;
    CHECK(graal_attach_thread(probe->isolate, &thread) == 0);
    CHECK(relang_runner_last_error(thread, NULL, 0) == 0);
    CHECK(relang_last_error(thread, NULL, 0) == 0);
    CHECK(open_runner(thread, 3, probe->semantics, "other-thread.pb", "v1", "42;") == -1);
    CHECK(call(thread, probe->runner, "{\"op\":\"status\"}") == -1);
    CHECK(relang_runner_result(thread, probe->runner, NULL, 0) == -1);
    CHECK(relang_runner_close(thread, probe->runner) == -1);
    CHECK(relang_runner_last_error(thread, NULL, 0) > 0);
    CHECK(relang_abi_version(thread) == -1);
    CHECK(relang_runner_abi_version(thread) == -1);
    CHECK(relang_step_result(thread, probe->module, NULL, 0) == -1);
    CHECK(relang_step(thread, probe->module, NULL, 0, NULL, 0) == -1);
    char reason[128] = {0};
    int n = relang_last_error(thread, reason, sizeof reason - 1);
    CHECK(n > 0 && n < (int)sizeof reason && strstr(reason, "owner thread"));
    CHECK(relang_validate(thread, probe->module, NULL, 0) == -1);
    CHECK(relang_unload(thread, probe->module) == -1);
    CHECK(relang_last_error(thread, NULL, 0) > 0);
    CHECK(graal_detach_thread(thread) == 0);
    return NULL;
}

static void wrong_isolate(Thread *owner, Handle runner, Handle module, Buffer artifact, const char *semantics) {
    Thread *other = NULL;
    CHECK(graal_create_isolate(NULL, NULL, &other) == 0);
    Handle local = open_runner(other, 3, semantics, "foreign.pb", "v1", "42;");
    Handle local_module = relang_load(other, artifact.bytes, artifact.length);
    CHECK(local > 0 && local_module > 0);
    CHECK(call(other, runner, "{\"op\":\"start\"}") == -1);
    CHECK(relang_runner_close(other, runner) == -1);
    CHECK(relang_step_result(other, module, NULL, 0) == -1);
    CHECK(relang_unload(other, module) == -1);
    CHECK(relang_runner_close(other, local) == 0);
    CHECK(relang_unload(other, local_module) == 0);
    CHECK(graal_tear_down_isolate(other) == 0);
    CHECK(relang_runner_close(owner, local) == -1);
    CHECK(relang_unload(owner, local_module) == -1);
}

static void terminal_panic(Thread *thread, const char *dir) {
    Buffer input = read_file(dir, "0-0.input");
    Buffer expected = read_file(dir, "panic.output");
    Buffer panic = read_file(dir, "panic.rbc");
    Buffer fault = read_file(dir, "fault.rbc");
    Handle first = relang_load(thread, panic.bytes, panic.length);
    Handle second = relang_load(thread, fault.bytes, fault.length);
    CHECK(first > 0 && second > 0 && first != second);
    CHECK(relang_step(thread, first, input.bytes, input.length, NULL, 0) == expected.length);
    CHECK(relang_step(thread, second, input.bytes, input.length, NULL, 0) == -4);
    CHECK(relang_step_result(thread, second, NULL, 0) == 0);
    char *output = malloc(expected.length);
    CHECK(output && relang_step_result(thread, first, output, expected.length) == expected.length);
    CHECK(!memcmp(output, expected.bytes, expected.length));
    CHECK(relang_unload(thread, first) == 0 && relang_unload(thread, second) == 0);
    free(input.bytes);
    free(expected.bytes);
    free(panic.bytes);
    free(fault.bytes);
    free(output);
}

static void managed(Thread *thread, Handle module, Buffer artifact, const char *semantics) {
    char start[] = "{\"op\":\"start\"}";
    char status[] = "{\"op\":\"status\"}";
    char malformed[] = "{\"op\":\"\xff\"}";
    CHECK(relang_runner_open(thread, NULL, 0) == -2);
    CHECK(relang_runner_open(thread, malformed, sizeof malformed - 1) == -2);
    CHECK(open_runner(thread, 0, semantics, "answer.pb", "v1", "42;") == -3);
    CHECK(open_runner(thread, 1, semantics, "answer.pb", "v1", "42;") == -3);
    CHECK(open_runner(thread, 2, semantics, "answer.pb", "v1", "42;") == -3);
    CHECK(open_runner(thread, 3, "wrong", "answer.pb", "v1", "42;") == -3);
    CHECK(access("answer.pb", F_OK) == -1 && errno == ENOENT);

    Handle runner = open_runner(thread, 3, semantics, "answer.pb", "v1", "42;");
    CHECK(runner > 0 && runner != module);
    CHECK(relang_step_result(thread, runner, NULL, 0) == -1);
    CHECK(relang_unload(thread, runner) == -1);
    CHECK(relang_runner_close(thread, module) == -1);
    CHECK(call(thread, module, start) == -1);
    CHECK(call(thread, runner, status) == -4);
    CHECK(relang_runner_call(thread, runner, NULL, 0) == -2);
    CHECK(relang_runner_call(thread, runner, start, -1) == -2);
    CHECK(call(thread, runner, malformed) == -2);
    CHECK(call(thread, runner, "{\"op\":\"start\",\"extra\":1}") == -2);
    CHECK(call(thread, runner, "{\"op\":\"start\",\"op\":\"start\"}") == -2);
    CHECK(access("answer.pb", F_OK) == -1 && errno == ENOENT);
    CHECK(access("answer.pb.inbox", F_OK) == -1 && errno == ENOENT);

    char *diagnostic = response(thread, 0);
    CHECK(relang_step(thread, module, NULL, 0, NULL, 0) == -2);
    int step_error = relang_last_error(thread, NULL, 0);
    CHECK(step_error > 0);
    char *again = response(thread, 0);
    CHECK(!strcmp(diagnostic, again));
    free(diagnostic);
    free(again);

    CHECK(call(thread, runner, start) == 0);
    ThreadProbe probe = {graal_get_isolate(thread), runner, module, semantics};
    CHECK(probe.isolate);
    pthread_t attached;
    CHECK(pthread_create(&attached, NULL, wrong_thread, &probe) == 0);
    CHECK(pthread_join(attached, NULL) == 0);
    CHECK(access("other-thread.pb.lock", F_OK) == -1 && errno == ENOENT);
    CHECK(relang_runner_last_error(thread, NULL, 0) == 0);
    CHECK(relang_last_error(thread, NULL, 0) == step_error);
    char *answer = response(thread, runner);
    CHECK(strstr(answer, "\"COMPLETED\"") && strstr(answer, "\"CCo=\""));
    Buffer checkpoint = read_file(".", "answer.pb");
    Buffer inbox = read_file(".", "answer.pb.inbox");
    CHECK(open_runner(thread, 3, semantics, "answer.pb", "v2", "42;") == -3);
    CHECK(open_runner(thread, 3, semantics, "answer.pb", "v1", "43;") == -3);
    CHECK(open_runner(thread, 3, semantics, "answer.pb/child", "v1", "42;") == -5);
    wrong_isolate(thread, runner, module, artifact, semantics);

    Handle second = open_runner(thread, 3, semantics, "second.pb", "v1", "43;");
    CHECK(second > 0 && second != runner);
    CHECK(call(thread, second, start) == 0);
    char *different = response(thread, second);
    CHECK(strstr(different, "\"CCs=\""));
    free(different);
    CHECK(call(thread, second, malformed) == -2);
    CHECK(relang_runner_last_error(thread, NULL, 0) > 0);
    CHECK(relang_runner_result(thread, second, NULL, 0) == 0);
    char sentinel = '#';
    CHECK(relang_runner_result(thread, second, &sentinel, 1) == 0 && sentinel == '#');
    CHECK(relang_runner_close(thread, second) == 0);
    CHECK(relang_runner_close(thread, second) == -1);
    CHECK(relang_runner_result(thread, second, NULL, 0) == -1);
    CHECK(call(thread, second, start) == -1);
    again = response(thread, runner);
    CHECK(!strcmp(answer, again));
    free(again);
    free(answer);
    CHECK(relang_runner_close(thread, runner) == 0);

    Handle reopened = open_runner(thread, 3, semantics, "answer.pb", "v1", "42;");
    CHECK(reopened > 0 && reopened != runner && reopened != second);
    CHECK(call(thread, reopened, status) == 0);
    answer = response(thread, reopened);
    CHECK(strstr(answer, "\"CCo=\""));
    free(answer);
    CHECK(relang_runner_close(thread, reopened) == 0);
    unchanged("answer.pb", checkpoint);
    unchanged("answer.pb.inbox", inbox);
}

int main(int argc, char **argv) {
    CHECK(argc == 3);
    Thread *thread = NULL;
    CHECK(graal_create_isolate(NULL, NULL, &thread) == 0);
    Buffer semantics = read_file(argv[1], "semantics");
    check_identity(thread, argv[2], semantics);
    Buffer artifact = read_file(argv[1], "queued.rbc");
    Handle module = relang_load(thread, artifact.bytes, artifact.length);
    CHECK(module > 0);
    module = queued(thread, module, artifact, argv[1], 0);
    terminal_panic(thread, argv[1]);
    empty_directory();
    managed(thread, module, artifact, semantics.bytes);
    module = queued(thread, module, artifact, argv[1], 1);
    CHECK(relang_unload(thread, module) == 0);
    CHECK(graal_tear_down_isolate(thread) == 0);
    free(artifact.bytes);
    free(semantics.bytes);
    puts("librelang: two queued traces (705), managed recovery and ABI checks passed");
    return EXIT_SUCCESS;
}
