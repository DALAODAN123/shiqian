#import "SQApp.h"

// Only one explicitly enrolled account. No credentials are sent through WebKit.
static NSUserDefaults *Prefs(void) { return [NSUserDefaults standardUserDefaults]; }
static NSInteger Today(void) {
    return (NSInteger)(([[NSDate date] timeIntervalSince1970] + 28800) / 86400);
}
static NSDictionary *Query(NSString *page) {
    return @{(__bridge id)kSecClass:(__bridge id)kSecClassGenericPassword,
             (__bridge id)kSecAttrService:@"cn.shijian.shiqian.daily",
             (__bridge id)kSecAttrAccount:page};
}
static NSData *Record(NSString *page) {
    NSMutableDictionary *q = [Query(page) mutableCopy];
    q[(__bridge id)kSecReturnData] = @YES;
    CFTypeRef item = NULL;
    if (SecItemCopyMatching((__bridge CFDictionaryRef)q,&item) != errSecSuccess) return nil;
    return (__bridge_transfer NSData *)item;
}
static BOOL Store(NSString *page, NSData *value) {
    NSMutableDictionary *q = [Query(page) mutableCopy];
    NSDictionary *attrs = @{(__bridge id)kSecValueData:value,
        (__bridge id)kSecAttrAccessible:(__bridge id)kSecAttrAccessibleWhenUnlockedThisDeviceOnly};
    OSStatus s = SecItemUpdate((__bridge CFDictionaryRef)q,(__bridge CFDictionaryRef)attrs);
    if (s == errSecItemNotFound) {
        [q addEntriesFromDictionary:attrs];
        s = SecItemAdd((__bridge CFDictionaryRef)q,NULL);
    }
    return s == errSecSuccess;
}
static void Warning(UIViewController *owner,NSString *msg) {
    UIAlertController *box = [UIAlertController alertControllerWithTitle:@"自动重登" message:msg preferredStyle:UIAlertControllerStyleAlert];
    [box addAction:[UIAlertAction actionWithTitle:@"知道了" style:UIAlertActionStyleDefault handler:nil]];
    [owner presentViewController:box animated:YES completion:nil];
}

@interface SQAccount ()
@property(nonatomic,strong) NSURLSession *session;
@property(nonatomic,strong) NSNumber *current;
@property(nonatomic,copy) NSString *page;
@end
@implementation SQAccount
- (NSDictionary *)state {
    NSString *page = [Prefs() stringForKey:@"agent"];
    if (!SQAgent(page)) return [NSDictionary dictionary];
    NSString *state = [Prefs() boolForKey:@"paused"] ? @"blocked" :
        [Prefs() integerForKey:@"attemptDay"] >= Today() ? @"used" : @"ready";
    return @{@"page":page,@"state":state};
}
- (void)forget:(NSString *)page {
    if (!SQAgent(page) || ![[Prefs() stringForKey:@"agent"] isEqualToString:page]) return;
    [self cancel:nil];
    [Prefs() removeObjectForKey:@"agent"];
    SecItemDelete((__bridge CFDictionaryRef)Query(page));
}
- (void)configure:(NSString *)page owner:(UIViewController *)owner {
    if (!SQAgent(page) || _current || owner.presentedViewController) return;
    NSString *previous = [Prefs() stringForKey:@"agent"];
    BOOL enabled = [previous isEqualToString:page];
    NSString *note = [NSString stringWithFormat:@"仅登录 %@\n请先核对域名。保存后仅在本机解锁时使用钥匙串，一键签到或每日首开时自动登录。两个域名合计每天最多尝试一次。需验证时由你处理。%@",
        [NSURL URLWithString:page].host, SQAgent(previous) && !enabled ? @"保存将替换原域名的设置。" : @""];
    UIAlertController *box = [UIAlertController alertControllerWithTitle:@"AgentRouter 自动重登" message:note preferredStyle:UIAlertControllerStyleAlert];
    [box addTextFieldWithConfigurationHandler:^(UITextField *x) {
        x.placeholder = @"邮箱或用户名"; x.autocapitalizationType = UITextAutocapitalizationTypeNone;
        x.autocorrectionType = UITextAutocorrectionTypeNo; x.textContentType = UITextContentTypeUsername;
    }];
    [box addTextFieldWithConfigurationHandler:^(UITextField *x) {
        x.placeholder = @"密码"; x.secureTextEntry = YES; x.textContentType = UITextContentTypePassword;
    }];
    __weak UIAlertController *weakBox = box;
    [box addAction:[UIAlertAction actionWithTitle:@"取消" style:UIAlertActionStyleCancel handler:nil]];
    if (enabled) [box addAction:[UIAlertAction actionWithTitle:@"关闭并删除" style:UIAlertActionStyleDestructive handler:^(UIAlertAction *a){
        [self forget:page];
        self.notify(@{@"op":@"changed",@"page":page,@"account":[self state]});
    }]];
    [box addAction:[UIAlertAction actionWithTitle:@"保存并开启" style:UIAlertActionStyleDefault handler:^(UIAlertAction *a){
        UITextField *user = weakBox.textFields[0], *pw = weakBox.textFields[1];
        if (!user.text.length || user.text.length>256 || !pw.text.length || pw.text.length>512) {
            Warning(owner,@"请填写有效的账号和密码。"); return;
        }
        NSData *data = [NSJSONSerialization dataWithJSONObject:@{@"username":user.text,@"password":pw.text} options:0 error:NULL];
        pw.text = @"";
        if (!data || !Store(page,data)) { Warning(owner,@"钥匙串保存失败，未开启新设置。"); return; }
        if (!enabled && SQAgent(previous)) [self forget:previous];
        [Prefs() setObject:page forKey:@"agent"];
        [Prefs() setBool:NO forKey:@"paused"];
        self.notify(@{@"op":@"changed",@"page":page,@"account":[self state]});
    }]];
    [owner presentViewController:box animated:YES completion:nil];
}
- (void)cancel:(NSNumber *)number {
    if (number && ![number isEqual:_current]) return;
    _current = nil; _page = nil; [_session invalidateAndCancel]; _session = nil;
}
- (void)finish:(NSString *)status {
    if (!_current) return;
    NSNumber *number = _current;
    if ([status isEqualToString:@"accountError"]) [Prefs() setBool:YES forKey:@"paused"];
    [self cancel:nil];
    self.notify(@{@"op":@"agentResult",@"id":number,@"status":status,@"account":[self state]});
}
- (void)URLSession:(NSURLSession *)session task:(NSURLSessionTask *)task
        willPerformHTTPRedirection:(NSHTTPURLResponse *)response newRequest:(NSURLRequest *)request
        completionHandler:(void (^)(NSURLRequest *))completion { completion(nil); }
- (void)request:(NSData *)body {
    BOOL signingIn = body != nil;
    NSURL *url = [NSURL URLWithString:[SQOrigin(_page) stringByAppendingString:signingIn ? @"/api/user/login" : @"/api/status"]];
    NSMutableURLRequest *r = [NSMutableURLRequest requestWithURL:url];
    [r setValue:@"application/json" forHTTPHeaderField:@"Accept"];
    if (signingIn) {
        r.HTTPMethod = @"POST"; r.HTTPBody = body;
        [r setValue:@"application/json" forHTTPHeaderField:@"Content-Type"];
    }
    NSNumber *sequence = _current;
    NSURLSession *requestSession = _session;
    [[_session dataTaskWithRequest:r completionHandler:^(NSData *bytes, NSURLResponse *response, NSError *err){
        if (requestSession != self.session || ![sequence isEqual:self.current]) return;
        NSInteger code = [(NSHTTPURLResponse *)response statusCode];
        if (code==429) return [self finish:@"limited"];
        if (code==403 || code==412 || code==428) return [self finish:@"verify"];
        if (signingIn && code==401) return [self finish:@"accountError"];
        NSString *unknown = signingIn ? @"loginUnknown" : @"network";
        if (err || code!=200 || !bytes || bytes.length>524288) return [self finish:unknown];
        id json = [NSJSONSerialization JSONObjectWithData:bytes options:0 error:NULL];
        if (![json isKindOfClass:[NSDictionary class]]) return [self finish:unknown];
        NSDictionary *data = [json[@"data"] isKindOfClass:[NSDictionary class]] ? json[@"data"] : nil;
        if (!signingIn) {
            if (![json[@"success"] isEqual:@YES] || !data || [data[@"password_login"] isEqual:@NO] ||
                [data[@"password_login_enabled"] isEqual:@NO]) return [self finish:@"needsRelogin"];
            if (![data[@"turnstile_check"] isEqual:@NO]) return [self finish:@"verify"];
            if ([UIApplication sharedApplication].applicationState != UIApplicationStateActive ||
                ![[self state][@"state"] isEqual:@"ready"] || ![[self state][@"page"] isEqual:self.page])
                return [self finish:@"needsRelogin"];
            NSData *local = Record(self.page);
            if (!local) return [self finish:@"accountError"];
            [Prefs() setInteger:Today() forKey:@"attemptDay"];
            [self request:local]; return;
        }
        for (NSString *key in @[@"require_2fa",@"requires_2fa",@"two_factor_required",@"mfa_required"])
            if ([data[key] isEqual:@YES]) return [self finish:@"verify"];
        NSString *note = [json[@"message"] isKindOfClass:[NSString class]] ? [json[@"message"] lowercaseString] : @"";
        for (NSString *word in @[@"验证",@"captcha",@"turnstile",@"2fa",@"two factor",@"challenge",@"otp",@"mfa"])
            if ([note containsString:word]) return [self finish:@"verify"];
        if ([note containsString:@"频繁"] || [note containsString:@"too many"]) return [self finish:@"limited"];
        if ([json[@"success"] isEqual:@NO]) return [self finish:@"accountError"];
        if (![json[@"success"] isEqual:@YES] || ![data[@"id"] isKindOfClass:[NSNumber class]] ||
            [data[@"id"] integerValue] <= 0 || ![data[@"username"] isKindOfClass:[NSString class]] ||
            ![data[@"username"] length]) return [self finish:unknown];
        [self finish:[data[@"checked_in"] isEqual:@YES] ? @"done" : @"loggedIn"];
    }] resume];
}
- (void)login:(NSString *)page number:(NSNumber *)number {
    if (_current || !SQAgent(page) || ![[self state][@"state"] isEqual:@"ready"] || ![[self state][@"page"] isEqual:page]) {
        self.notify(@{@"op":@"agentResult",@"id":number,@"status":@"needsRelogin",@"account":[self state]}); return;
    }
    _current = number; _page = page;
    NSURLSessionConfiguration *cfg = [NSURLSessionConfiguration ephemeralSessionConfiguration];
    cfg.HTTPShouldSetCookies = NO; cfg.HTTPCookieStorage = nil; cfg.URLCache = nil; cfg.URLCredentialStorage = nil;
    cfg.timeoutIntervalForResource = 9;
    _session = [NSURLSession sessionWithConfiguration:cfg delegate:self delegateQueue:[NSOperationQueue mainQueue]];
    [self request:nil];
}
@end
