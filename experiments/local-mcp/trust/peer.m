#import <Foundation/Foundation.h>
#import <Security/Security.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <sys/un.h>
#include <unistd.h>
#include "anchor.h"

static NSString *hex(const unsigned char *bytes, size_t count) {
    NSMutableString *s = [NSMutableString string];
    for (size_t i = 0; i < count; i++) [s appendFormat:@"%02x", bytes[i]];
    return s;
}

static NSData *decode(NSString *s) {
    return [[NSData alloc] initWithBase64EncodedString:s options:0];
}

// Fixed ASCII prefix, epoch, ordered app/helper pins, local nonce, then base64 DER.
static NSString *ticket(void) {
    unsigned char random[32];
    if (SecRandomCopyBytes(kSecRandomDefault, sizeof random, random)) exit(10);
    NSString *nonce = hex(random, sizeof random);
    puts(nonce.UTF8String);
    char line[320];
    if (!fgets(line, sizeof line, stdin)) exit(11);
    size_t length = strcspn(line, "\n");
    if (line[length] != '\n' || length <= 165) exit(11);
    line[length] = 0;
    NSString *s = [NSString stringWithCString:line encoding:NSASCIIStringEncoding];
    if (![s hasPrefix:@"lab1/"]) exit(11);
    NSString *message = [s substringToIndex:165];
    NSData *sig = decode([s substringFromIndex:165]);
    NSDictionary *attrs = @{(id)kSecAttrKeyType: (id)kSecAttrKeyTypeECSECPrimeRandom,
                            (id)kSecAttrKeyClass: (id)kSecAttrKeyClassPublic};
    SecKeyRef key = SecKeyCreateWithData((CFDataRef)decode(ANCHOR), (CFDictionaryRef)attrs, NULL);
    if (!key || !sig || !SecKeyVerifySignature(key, kSecKeyAlgorithmECDSASignatureMessageX962SHA256,
            (CFDataRef)[message dataUsingEncoding:NSASCIIStringEncoding], (CFDataRef)sig, NULL)) exit(12);
    CFRelease(key);
    if (![[message substringFromIndex:101] isEqual:nonce]) exit(13);
    return message;
}

static BOOL matches(SecCodeRef code, NSString *pin) {
    NSString *rule = [NSString stringWithFormat:@"cdhash H\"%@\"", pin];
    SecRequirementRef req;
    if (SecRequirementCreateWithString((CFStringRef)rule, 0, &req)) exit(14);
    OSStatus status = SecCodeCheckValidity(code, kSecCSStrictValidate, req);
    CFRelease(req);
    return status == errSecSuccess;
}

static void check(int fd, NSString *message) {
    audit_token_t token;
    socklen_t size = sizeof(token);
    uid_t uid;
    gid_t gid;
    if (getpeereid(fd, &uid, &gid) || uid != geteuid() ||
        getsockopt(fd, SOL_LOCAL, LOCAL_PEERTOKEN, &token, &size) || size != sizeof(token)) exit(15);
    NSDictionary *attrs = @{(id)kSecGuestAttributeAudit: [NSData dataWithBytes:&token length:size]};
    SecCodeRef self, peer;
    if (SecCodeCopySelf(0, &self) ||
        SecCodeCopyGuestWithAttributes(NULL, (CFDictionaryRef)attrs, 0, &peer)) exit(16);
    BOOL own = matches(self, [message substringWithRange:NSMakeRange(APP ? 21 : 61, 40)]);
    BOOL other = matches(peer, [message substringWithRange:NSMakeRange(APP ? 61 : 21, 40)]);
    CFRelease(self);
    CFRelease(peer);
    printf("build=%d self=%d peer=%d\n", BUILD, own, other);
    // Keep both guests alive until both dynamic checks finish.
    if (getchar() != 'G' || !own || !other) exit(17);
}

int main(int argc, char **argv) {
    @autoreleasepool {
        alarm(PEER_TIMEOUT);
        setbuf(stdout, NULL);
        struct sockaddr_un addr = {.sun_family = AF_UNIX};
        if (argc != 2 || strlcpy(addr.sun_path, argv[1], sizeof addr.sun_path) >= sizeof addr.sun_path)
            return 20;
        int fd = socket(AF_UNIX, SOCK_STREAM, 0);
#if APP
        umask(0077);
        if (bind(fd, (struct sockaddr *)&addr, sizeof addr) || chmod(argv[1], 0600) || listen(fd, 1))
            { perror("listener"); return 21; }
        puts("ready");
        int listener = fd;
        fd = accept(listener, NULL, NULL);
        close(listener);
        if (fd < 0) return 22;
#else
        if (connect(fd, (struct sockaddr *)&addr, sizeof addr)) return 23;
#endif
        NSString *message = ticket();
        check(fd, message);
        // Agree on the same epoch and pair before any simulated read.
        char prefix[101];
        if (write(fd, message.UTF8String, sizeof prefix) != sizeof prefix ||
            recv(fd, prefix, sizeof prefix, MSG_WAITALL) != sizeof prefix ||
            memcmp(prefix, message.UTF8String, sizeof prefix)) return 24;
#if APP
        BOOL grant = NO;
        for (;;) {
            int command = getchar();
            if (command == 'A') grant = YES; // private fixture input only
            else if (command == 'R') {
                if (write(fd, grant ? "Y" : "N", 1) != 1) return 25;
            } else return command == 'Q' ? 0 : 26;
        }
#else
        char reply;
        ssize_t n;
        while ((n = read(fd, &reply, 1)) == 1) puts(reply == 'Y' ? "synthetic" : "forbidden");
        return n == 0 ? 0 : 27;
#endif
    }
}
