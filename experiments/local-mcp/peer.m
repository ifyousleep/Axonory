#import <Foundation/Foundation.h>
#import <Security/Security.h>
#include <sys/socket.h>
#include <sys/un.h>
#include <sys/stat.h>
#include <poll.h>
#include <unistd.h>

#if PAIR_LAB
#include "trust/attest.h"

// Separate fixture control socket. MCP stdin/stdout carry no authority traffic.
static void confirmBuild(int fd, const char *path) {
    struct sockaddr_un addr = {.sun_family = AF_UNIX};
    int n = snprintf(addr.sun_path, sizeof addr.sun_path, "%s.trust", path);
    if (n < 0 || n >= sizeof addr.sun_path) exit(30);
    int control = socket(AF_UNIX, SOCK_STREAM, 0);
    if (control < 0 || connect(control, (struct sockaddr *)&addr, sizeof addr)) exit(31);
    FILE *input = fdopen(control, "r"), *output = fdopen(dup(control), "w");
    if (!input || !output) exit(32);
    attest(fd, input, output);
    fclose(input);
    fclose(output);
}
#endif

// Test supervisor supplies the other build's expected hash out of band.
static void verify(int fd, const char *pin) {
    audit_token_t token;
    socklen_t size = sizeof(token);
    uid_t uid;
    gid_t gid;
    if (getpeereid(fd, &uid, &gid) || uid != geteuid() ||
        getsockopt(fd, SOL_LOCAL, LOCAL_PEERTOKEN, &token, &size) || size != sizeof(token))
        exit(21);
    NSDictionary *attrs = @{(__bridge NSString *)kSecGuestAttributeAudit:
                                [NSData dataWithBytes:&token length:size]};
    SecCodeRef code;
    OSStatus status = SecCodeCopyGuestWithAttributes(NULL, (__bridge CFDictionaryRef)attrs, 0, &code);
    if (status) { fprintf(stderr, "guest %d\n", (int)status); exit(22); }
    NSString *hash = @(pin);
    NSCharacterSet *hex = [NSCharacterSet characterSetWithCharactersInString:@"0123456789abcdef"];
    if (hash.length != 40 || [hash rangeOfCharacterFromSet:hex.invertedSet].location != NSNotFound)
        exit(23);
    NSString *rule = [NSString stringWithFormat:@"cdhash H\"%@\"", hash];
    SecRequirementRef req;
    if (SecRequirementCreateWithString((__bridge CFStringRef)rule, 0, &req)) exit(24);
    status = SecCodeCheckValidity(code, kSecCSStrictValidate, req);
    if (status) { fprintf(stderr, "validity %d\n", (int)status); exit(25); }
    CFRelease(req);
    CFRelease(code);
}

static void sendByte(int fd, char byte) {
    if (write(fd, &byte, 1) != 1) exit(26);
}

static char receiveByte(int fd) {
    char byte;
    if (read(fd, &byte, 1) != 1) { fprintf(stderr, "EOF\n"); exit(0); }
    return byte;
}

static NSArray *names(void) {
    return @[@"search_notes", @"read_note", @"list_projects", @"list_tasks", @"list_inbox"];
}

#if !AXONORY_SYNTHETIC_LAB
#error "Synthetic lab only: stdin drives fake owner state and worker completion"
#endif

static double nowSeconds(void) {
    return clock_gettime_nsec_np(CLOCK_MONOTONIC_RAW) / 1e9;
}

// One connection, one operation at a time. Control input belongs to the app only.
#if APP
// The verified socket and this single-use process are the channel boundary.
typedef struct {
    int owner, vault, generation;
    BOOL read;
} Selection;

static BOOL permits(Selection grant, Selection current) {
    return grant.read && current.read && grant.owner == current.owner &&
        grant.vault == current.vault && grant.generation == current.generation;
}

static void run(int fd) {
    sendByte(fd, 'V');
    if (receiveByte(fd) != 'V') exit(27);
    puts("verified");
    enum { fresh, pending, approved } state = fresh;
    double deadline = INFINITY;
    BOOL held = NO, cancelling = NO;
    Selection current = {1, 1, 1, YES}, grant = {0};
    double offset = 0;
    while (YES) {
        struct pollfd fds[] = {{0, POLLIN, 0}, {fd, POLLIN, 0}};
        if (poll(fds, 2, 100) < 0) return;
        double now = nowSeconds() + offset;
        if (now >= deadline) { puts("expired"); return; }
        if (fds[0].revents) {
            char action = receiveByte(0);
            // Supervisor stdin only, never IPC. A transition kills this single-use
            // owner before another command (including a switch back) can run.
            switch (action) {
                case 'T': offset += 901; continue;
                case 'O': current.owner ^= 1; break;
                case 'V': current.vault ^= 1; break;
                case 'G': current.generation++; break;
                case 'S': current.read = !current.read; break;
                case 'R': return;
            }
            if (state == approved && !permits(grant, current)) return;
            if (action == 'F' && held && state == approved) {
                held = NO;
                if (cancelling) {
                    cancelling = NO;
                    sendByte(fd, 'K'); // terminal, no result or idle renewal
                    continue;
                }
                deadline = now + 900;
                sendByte(fd, 'R');
                continue;
            }
            if (action != 'A' || state != pending) return;
            grant = current;
            state = approved;
            deadline = now + 900;
            sendByte(fd, '+');
            puts("approved");
        }
        if (!fds[1].revents) continue;
        char op = receiveByte(fd);
        if (op == 'X' && state == approved && !cancelling) {
            if (held) {
                cancelling = YES;
                puts("cancelling");
            } else {
                sendByte(fd, 'K'); // completion already crossed the cancel
            }
            continue;
        }
        if (held) return;
        if (op == 'P' && state == fresh) {
            state = pending;
            deadline = now + 60;
            char code[7];
            snprintf(code, sizeof(code), "%06u", arc4random_uniform(1000000));
            printf("Compare %s for synthetic reads only\n", code);
            sendByte(fd, 'C');
            if (write(fd, code, 6) != 6) return;
        } else if (op >= '0' && op < '0' + (int)names().count &&
                   state == approved && permits(grant, current)) {
            if (op == '1') {
                held = YES; // deterministic revocation barrier
                puts("held");
            } else {
                deadline = now + 900;
                sendByte(fd, 'R');
            }
        } else {
            sendByte(fd, '-');
        }
    }
}
#else
static void emit(NSDictionary *object) {
    NSData *data = [NSJSONSerialization dataWithJSONObject:object options:0 error:NULL];
    fwrite(data.bytes, 1, data.length, stdout);
    puts("");
}

static void reply(id key, id result) {
    emit(@{@"jsonrpc":@"2.0", @"id":key, @"result":result});
}

static void errorReply(id key, int code) {
    emit(@{@"jsonrpc":@"2.0", @"id":key ?: NSNull.null,
           @"error":@{@"code":@(code), @"message":@"Rejected"}});
}

static void content(id key, NSString *text, BOOL failed) {
    reply(key, @{@"content":@[@{@"type":@"text", @"text":text}], @"isError":@(failed)});
}

static BOOL only(NSDictionary *dict, NSArray *keys) {
    return [dict isKindOfClass:NSDictionary.class] &&
        [[NSSet setWithArray:dict.allKeys] isSubsetOfSet:[NSSet setWithArray:keys]];
}

static void run(int fd, BOOL june, BOOL stable) {
    sendByte(fd, 'V');
    if (receiveByte(fd) != 'V') exit(27);
    enum { start, negotiated, ready } phase = start;
    BOOL granted = NO;
    id inflight = nil;
#if PAIR_LAB
    NSUInteger fixture = NSNotFound;
    NSArray *samples = @[@"Luna, Atlas", @"Luna: blue telescope. Atlas: red map.",
                         @"Project: Observatory", @"Task: polish lens", @"Inbox: star chart"];
#endif
    double cancelUntil = INFINITY;
    NSMutableData *line = [NSMutableData data];
    while (YES) @autoreleasepool {
        struct pollfd fds[] = {{0, POLLIN, 0}, {fd, POLLIN, 0}};
        int timeout = isfinite(cancelUntil) ? 50 : -1;
        int readyCount = poll(fds, 2, timeout);
        if (readyCount < 0 || nowSeconds() >= cancelUntil) return;
        if (!readyCount) continue;
        if (fds[1].revents) {
            char event = receiveByte(fd);
            if (event == '+') {
                granted = YES;
                if (stable) continue;
                emit(@{@"jsonrpc":@"2.0", @"method":@"notifications/tools/list_changed"});
                fprintf(stderr, "list_changed sent\n");
                continue;
            }
            if (!inflight) return;
#if PAIR_LAB
            if (!isfinite(cancelUntil) && fixture < samples.count && (event == '-' || event == 'R'))
                fprintf(stderr, "%s %s\n", [names()[fixture] UTF8String],
                        event == '-' ? "denied" : "completed");
#endif
            if (isfinite(cancelUntil)) {
                if (event == 'R' || event == '-') continue; // raced completion
                if (event != 'K') return;
                cancelUntil = INFINITY; // only the terminal ack frees inflight
            } else if (event == 'C') {
                char code[7] = {};
                if (recv(fd, code, 6, MSG_WAITALL) != 6 || strspn(code, "0123456789") != 6) return;
                content(inflight, @(code), NO);
            } else if (event == 'R' && granted) {
#if PAIR_LAB
                if (fixture >= samples.count) return;
                content(inflight, samples[fixture], NO);
#else
                content(inflight, @"synthetic", NO);
#endif
            } else if (event == '-') {
                if (stable) {
                    reply(inflight, @{@"isError":@YES, @"structuredContent":@{@"code":@"forbidden"},
                        @"content":@[@{@"type":@"text", @"text":@"forbidden"}]});
                } else content(inflight, @"forbidden", YES);
            } else return;
            inflight = nil;
            continue;
        }
        char byte = receiveByte(0);
        if (byte != '\n') {
            if (line.length >= 65536) { errorReply(nil, -32600); return; }
            [line appendBytes:&byte length:1];
            continue;
        }
        NSDictionary *msg = [NSJSONSerialization JSONObjectWithData:line options:0 error:NULL];
        line.length = 0;
        if (!msg) { errorReply(nil, -32700); continue; }
        id key = [msg isKindOfClass:NSDictionary.class] ? msg[@"id"] : nil;
        if (key && ![key isKindOfClass:NSString.class] &&
            (![key isKindOfClass:NSNumber.class] || CFGetTypeID((__bridge CFTypeRef)key) == CFBooleanGetTypeID())) {
            errorReply(nil, -32600); continue;
        }
        if (!only(msg, @[@"jsonrpc", @"method", @"id", @"params"]) ||
            ![msg[@"jsonrpc"] isEqual:@"2.0"] || ![msg[@"method"] isKindOfClass:NSString.class]) {
            errorReply(key, -32600); continue;
        }
        NSString *method = msg[@"method"];
        NSDictionary *params = msg[@"params"] ?: @{};
        if (!key) {
            if (stable && inflight && [method isEqual:@"notifications/cancelled"] &&
                only(params, @[@"requestId", @"reason", @"_meta"]) &&
                [params[@"requestId"] isEqual:inflight] &&
                CFGetTypeID((__bridge CFTypeRef)params[@"requestId"]) != CFBooleanGetTypeID()) {
                if (!granted) return; // A cancelled pairing must not survive.
                if (!isfinite(cancelUntil)) {
                    cancelUntil = nowSeconds() + 1;
                    sendByte(fd, 'X');
                }
            }
            if (phase == negotiated && [method isEqual:@"notifications/initialized"] && only(params, @[@"_meta"])) {
                phase = ready;
                fprintf(stderr, "initialized\n");
            }
            continue;
        }
        if ([key isEqual:inflight]) { errorReply(key, -32600); return; }
        if ([method isEqual:@"server/discover"]) {
            errorReply(key, -32601);
            fprintf(stderr, "server/discover -32601\n");
            continue;
        }
        if ([method isEqual:@"initialize"] && phase == start &&
            only(params, @[@"protocolVersion", @"clientInfo", @"capabilities", @"_meta"]) &&
            [params[@"protocolVersion"] isKindOfClass:NSString.class]) {
            NSString *offered = params[@"protocolVersion"];
            if ([offered rangeOfString:@"^[0-9]{4}-[0-9]{2}-[0-9]{2}$" options:NSRegularExpressionSearch].length == 10)
                fprintf(stderr, "offer %s\n", offered.UTF8String);
            NSString *version = june && [offered isEqual:@"2025-06-18"] ? offered : @"2025-11-25";
            phase = negotiated;
            reply(key, @{@"protocolVersion":version, @"capabilities":@{@"tools":@{@"listChanged":(stable ? @NO : @YES)}},
                         @"serverInfo":@{@"name":@"lab", @"version":@"1"}});
            fprintf(stderr, "reply %s tools.listChanged=%s\n", version.UTF8String, stable ? "false" : "true");
        } else if ([method isEqual:@"ping"]) {
            reply(key, @{});
        } else if (phase != ready) {
            errorReply(key, -32600);
        } else if ([method isEqual:@"tools/list"]) {
            fprintf(stderr, "tools/list request\n");
            if (!only(params, @[@"_meta", @"cursor"]) ||
                (params[@"cursor"] && ![params[@"cursor"] isKindOfClass:NSString.class]) ||
                (params[@"_meta"] && ![params[@"_meta"] isKindOfClass:NSDictionary.class])) {
                errorReply(key, -32602); continue;
            }
            NSMutableArray *tools = [NSMutableArray array];
            NSArray *inventory = stable ? [@[@"pair_axonory"] arrayByAddingObjectsFromArray:names()]
                                        : (granted ? names() : @[@"pair_axonory"]);
            for (NSString *name in inventory) {
                BOOL read = ![name isEqual:@"pair_axonory"];
                NSMutableDictionary *tool = [@{@"name":name, @"inputSchema":@{@"type":@"object",
                    @"properties":@{}, @"additionalProperties":@NO}, @"annotations":@{@"readOnlyHint":@(read)}} mutableCopy];
                if (stable) tool[@"description"] = read ? @"Synthetic read requiring local approval."
                                                       : @"Request a local comparison code.";
                [tools addObject:tool];
            }
            fprintf(stderr, "list %s\n", stable ? "static" : (granted ? "reads" : "pair"));
            reply(key, @{@"tools":tools});
        } else if ([method isEqual:@"tools/call"]) {
            if (!only(params, @[@"name", @"arguments", @"_meta"]) ||
                !only(params[@"arguments"] ?: @{}, @[]) || ![params[@"name"] isKindOfClass:NSString.class]) {
                errorReply(key, -32602); continue;
            }
            NSString *name = params[@"name"];
            NSUInteger index = [names() indexOfObject:name];
            if (inflight) { content(key, @"busy", YES); continue; }
            if ([name isEqual:@"pair_axonory"]) sendByte(fd, 'P');
            else if (index != NSNotFound) sendByte(fd, '0' + index);
            else { content(key, @"forbidden", YES); continue; }
#if PAIR_LAB
            fixture = index;
#endif
            inflight = key;
        } else errorReply(key, -32601);
    }
}
#endif

int main(int argc, char **argv) {
    @autoreleasepool {
#if APP
        if (argc != 3) return 1;
#else
        if (argc != 4 || (strcmp(argv[3], "baseline") && strcmp(argv[3], "dual") &&
                          strcmp(argv[3], "static"))) return 1;
#endif
        setbuf(stdout, NULL);
        signal(SIGPIPE, SIG_IGN);
        umask(077);
        struct sockaddr_un addr = {.sun_family = AF_UNIX};
        if (strlcpy(addr.sun_path, argv[1], sizeof(addr.sun_path)) >= sizeof(addr.sun_path)) return 2;
        int fd = socket(AF_UNIX, SOCK_STREAM, 0);
        if (fd < 0) return 3;
#if APP
        if (bind(fd, (struct sockaddr *)&addr, sizeof(addr)) ||
            chmod(argv[1], 0600) || listen(fd, 1)) return 4;
        printf("ready %d\n", BUILD);
        int client = accept(fd, NULL, NULL);
        close(fd);
        if (client < 0) return 5;
        fd = client;
#else
        if (connect(fd, (struct sockaddr *)&addr, sizeof(addr))) return 6;
        fprintf(stderr, "helper %d\n", BUILD);
#endif
        verify(fd, argv[2]);
#if PAIR_LAB
        confirmBuild(fd, argv[1]);
#endif
#if APP
        run(fd);
#else
        run(fd, strcmp(argv[3], "baseline") != 0, !strcmp(argv[3], "static"));
#endif
    }
}
