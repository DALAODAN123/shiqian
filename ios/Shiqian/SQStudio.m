#import "SQApp.h"

// The bundled dashboard sees only a configuration id and its bound service.
// Site WKWebViews never have access to this handler or these keychain items.
static NSString *TextValue(id value) {
    return [value isKindOfClass:NSString.class] ? value : @"";
}
static BOOL ValidID(NSString *uid) {
    return uid.length == 32 && [uid rangeOfCharacterFromSet:
        [[NSCharacterSet characterSetWithCharactersInString:@"0123456789abcdef"] invertedSet]].location == NSNotFound;
}
static BOOL ValidBase(NSString *base) {
    NSURL *u = [NSURL URLWithString:base];
    return base.length <= 1000 && [u.scheme isEqual:@"https"] && u.host.length && !u.user && !u.password &&
        (!u.port || (u.port.integerValue > 0 && u.port.integerValue <= 65535)) &&
        !u.query && !u.fragment && ![base containsString:@"\\"] && [base hasSuffix:@"/v1"] &&
        [u.absoluteString isEqual:base] && [u.standardizedURL.absoluteString isEqual:base];
}
static NSDictionary *Key(NSString *uid) {
    return @{(__bridge id)kSecClass:(__bridge id)kSecClassGenericPassword,
             (__bridge id)kSecAttrService:@"cn.shijian.shiqian.ai.v1",
             (__bridge id)kSecAttrAccount:uid};
}
static NSString *ReadKey(NSString *uid,NSString *base) {
    NSMutableDictionary *q = [Key(uid) mutableCopy];
    q[(__bridge id)kSecReturnData] = @YES;
    CFTypeRef item = NULL;
    if (SecItemCopyMatching((__bridge CFDictionaryRef)q,&item) != errSecSuccess) return nil;
    NSData *data = CFBridgingRelease(item);
    NSDictionary *v = [NSJSONSerialization JSONObjectWithData:data options:0 error:NULL];
    return [v isKindOfClass:NSDictionary.class] && [v[@"base"] isEqual:base] ? TextValue(v[@"key"]) : nil;
}
static BOOL WriteKey(NSString *uid, NSString *base, NSString *key) {
    if (!key.length || key.length > 4096 || [key rangeOfCharacterFromSet:
            [[NSCharacterSet characterSetWithRange:NSMakeRange(33,94)] invertedSet]].location != NSNotFound) return NO;
    NSData *data = [NSJSONSerialization dataWithJSONObject:@{@"base":base,@"key":key} options:0 error:NULL];
    if (!data) return NO;
    NSDictionary *attrs = @{(__bridge id)kSecValueData:data,
        (__bridge id)kSecAttrAccessible:(__bridge id)kSecAttrAccessibleWhenUnlockedThisDeviceOnly};
    NSMutableDictionary *q = [Key(uid) mutableCopy];
    OSStatus s = SecItemUpdate((__bridge CFDictionaryRef)q,(__bridge CFDictionaryRef)attrs);
    if (s == errSecItemNotFound) {
        [q addEntriesFromDictionary:attrs];
        s = SecItemAdd((__bridge CFDictionaryRef)q,NULL);
    }
    return s == errSecSuccess;
}
static NSDictionary *Failure(NSString *note) { return @{@"error":note}; }
static NSArray *List(id v) { return [v isKindOfClass:NSArray.class] ? v : @[]; }
static NSString *Message(id obj, NSString *type) {
    if (![obj isKindOfClass:NSDictionary.class]) return @"";
    id content = obj[@"content"];
    if ([content isKindOfClass:NSString.class]) return content;
    NSMutableString *s = [NSMutableString string];
    for (id part in List(content)) if ([part isKindOfClass:NSDictionary.class] && [part[@"type"] isEqual:type])
        [s appendString:TextValue(part[@"text"])];
    return s;
}
static NSDictionary *Parse(id json, NSString *type) {
    if (![json isKindOfClass:NSDictionary.class] || (json[@"error"] && json[@"error"] != NSNull.null))
        return Failure(@"响应格式或服务状态异常，请核对配置");
    if ([type isEqual:@"models"]) {
        NSMutableOrderedSet *models = [NSMutableOrderedSet orderedSet];
        for (id row in List(json[@"data"])) if ([row isKindOfClass:NSDictionary.class]) {
            NSString *name = [TextValue(row[@"id"]) stringByTrimmingCharactersInSet:NSCharacterSet.whitespaceAndNewlineCharacterSet];
            if (name.length && name.length <= 256) [models addObject:name];
        }
        return models.count ? @{@"models":models.array} : Failure(@"未获取到模型，可手动添加");
    }
    NSMutableDictionary *result = [@{@"returned":TextValue(json[@"model"])} mutableCopy];
    NSMutableString *answer = [NSMutableString string];
    if ([type isEqual:@"responses"]) {
        [answer appendString:TextValue(json[@"output_text"])];
        if (!answer.length) for (id item in List(json[@"output"])) {
            if ([item isKindOfClass:NSDictionary.class] && [item[@"type"] isEqual:@"message"])
                [answer appendString:Message(item,@"output_text")];
        }
        if (TextValue(json[@"status"]).length && ![json[@"status"] isEqual:@"completed"]) result[@"error"]=@"回复未完成";
    } else {
        id choice = List(json[@"choices"]).firstObject;
        if ([choice isKindOfClass:NSDictionary.class]) [answer appendString:Message(choice[@"message"],@"text")];
    }
    if (![answer stringByTrimmingCharactersInSet:NSCharacterSet.whitespaceAndNewlineCharacterSet].length)
        result[@"error"]=@"未收到文本回复，请检查协议或模型";
    result[@"answer"]=answer;
    if ([json[@"usage"] isKindOfClass:NSDictionary.class]) {
        NSMutableDictionary *usage = [NSMutableDictionary dictionary];
        for (NSString *k in @[@"input_tokens",@"output_tokens",@"prompt_tokens",@"completion_tokens",@"total_tokens"])
            if ([json[@"usage"][k] isKindOfClass:NSNumber.class]) usage[k]=json[@"usage"][k];
        result[@"usage"]=usage;
    }
    return result;
}
static BOOL Echoes(id v, NSString *token) {
    if ([v isKindOfClass:NSString.class]) return [v containsString:token];
    if ([v isKindOfClass:NSDictionary.class]) v = [v allValues];
    for (id item in List(v)) if (Echoes(item,token)) return YES;
    return NO;
}

@interface SQStudio ()
@property(nonatomic,strong) NSURLSession *session;
@property(nonatomic,strong) NSMutableDictionary *calls;
@property(nonatomic,strong) NSOperationQueue *disk;
@property(nonatomic,strong) NSURL *releasePage;
@property(nonatomic) BOOL checking;
@property(nonatomic) NSUInteger generation;
@end

@implementation SQStudio
- (instancetype)init {
    if ((self = [super init])) {
        _calls = [NSMutableDictionary dictionary];
        _disk = [NSOperationQueue new]; _disk.maxConcurrentOperationCount = 1;
    }
    return self;
}
- (NSDictionary *)keyBases {
    return [NSUserDefaults.standardUserDefaults dictionaryForKey:@"ai.services"] ?: @{};
}
- (void)remember:(NSString *)uid base:(NSString *)base {
    NSMutableDictionary *keys = [self.keyBases mutableCopy];
    if (base) keys[uid]=base; else [keys removeObjectForKey:uid];
    [NSUserDefaults.standardUserDefaults setObject:keys forKey:@"ai.services"];
    self.notify(@{@"op":@"aiKey",@"id":uid,@"base":base ?: @""});
}
- (void)edit:(NSString *)uid base:(NSString *)base owner:(UIViewController *)owner {
    if (!ValidBase(base) || owner.presentedViewController) return;
    UIAlertController *box = [UIAlertController alertControllerWithTitle:@"保存 API Key"
        message:[@"仅向以下地址发送密钥。请核对服务和域名。\n" stringByAppendingString:base]
        preferredStyle:UIAlertControllerStyleAlert];
    [box addTextFieldWithConfigurationHandler:^(UITextField *x) {
        x.placeholder=@"API Key"; x.secureTextEntry=YES; x.autocapitalizationType=UITextAutocapitalizationTypeNone;
        x.autocorrectionType=UITextAutocorrectionTypeNo;
    }];
    __weak UIAlertController *weakBox = box;
    [box addAction:[UIAlertAction actionWithTitle:@"取消" style:UIAlertActionStyleCancel handler:nil]];
    [box addAction:[UIAlertAction actionWithTitle:@"存入钥匙串" style:UIAlertActionStyleDefault handler:^(UIAlertAction *a) {
        UITextField *field=weakBox.textFields.firstObject;
        BOOL ok=WriteKey(uid,base,[field.text stringByTrimmingCharactersInSet:NSCharacterSet.whitespaceAndNewlineCharacterSet]);
        field.text=@"";
        if (ok) [self remember:uid base:base];
        else self.notify(@{@"op":@"aiError",@"message":@"未能保存，请核对密钥格式和钥匙串权限"});
    }]];
    [owner presentViewController:box animated:YES completion:nil];
}
- (NSURLSession *)client {
    if (!_session) {
        NSURLSessionConfiguration *cfg = NSURLSessionConfiguration.ephemeralSessionConfiguration;
        cfg.HTTPShouldSetCookies=NO; cfg.HTTPCookieStorage=nil; cfg.URLCache=nil; cfg.URLCredentialStorage=nil;
        cfg.timeoutIntervalForResource=600;
        _session=[NSURLSession sessionWithConfiguration:cfg delegate:self delegateQueue:NSOperationQueue.mainQueue];
    }
    return _session;
}
- (void)URLSession:(NSURLSession *)s task:(NSURLSessionTask *)task willPerformHTTPRedirection:(NSHTTPURLResponse *)r
        newRequest:(NSURLRequest *)request completionHandler:(void (^)(NSURLRequest *))done { done(nil); }
- (void)reply:(NSNumber *)seq result:(NSDictionary *)result {
    self.notify(@{@"op":@"aiResult",@"seq":seq,@"result":result});
}
- (void)start:(NSDictionary *)spec {
    NSString *uid=TextValue(spec[@"id"]), *base=TextValue(spec[@"base"]), *type=TextValue(spec[@"type"]);
    NSNumber *seq=spec[@"seq"];
    NSString *path=@{@"models":@"/models",@"chat":@"/chat/completions",@"responses":@"/responses"}[type];
    NSInteger seconds=[spec[@"timeout"] integerValue];
    if (![seq isKindOfClass:NSNumber.class]) return;
    if (!path || !ValidID(uid) || !ValidBase(base) || seconds<1 || seconds>600 || _calls.count>=5 ||
        ![self.keyBases[uid] isEqual:base]) { [self reply:seq result:Failure(@"请求配置无效")]; return; }
    NSURL *url=[NSURL URLWithString:[base stringByAppendingString:path]];
    NSString *token=ReadKey(uid,base);
    if (!token.length) { [self reply:seq result:Failure(@"请重新设置 API Key")]; return; }
    NSMutableURLRequest *r=[NSMutableURLRequest requestWithURL:url];
    r.timeoutInterval=seconds;
    [r setValue:[@"Bearer " stringByAppendingString:token] forHTTPHeaderField:@"Authorization"];
    [r setValue:@"application/json" forHTTPHeaderField:@"Accept"];
    if (![type isEqual:@"models"]) {
        NSString *model=TextValue(spec[@"model"]), *prompt=TextValue(spec[@"prompt"]);
        if (!model.length || model.length>256 || !prompt.length || prompt.length>16000) {
            [self reply:seq result:Failure(@"请检查模型和提示词")]; return;
        }
        NSMutableDictionary *body=[@{@"model":model,@"stream":@NO} mutableCopy];
        if ([type isEqual:@"chat"]) body[@"messages"]=@[@{@"role":@"user",@"content":prompt}];
        else body[@"input"]=prompt;
        r.HTTPMethod=@"POST";
        r.HTTPBody=[NSJSONSerialization dataWithJSONObject:body options:0 error:NULL];
        [r setValue:@"application/json" forHTTPHeaderField:@"Content-Type"];
    }
    NSURLSessionDataTask *task=[self.client dataTaskWithRequest:r];
    NSNumber *key=@(task.taskIdentifier);
    _calls[key]=[@{@"seq":seq,@"type":type,@"data":[NSMutableData data],@"task":task,
                  @"start":NSDate.date} mutableCopy];
    [task resume];
    __weak SQStudio *weak = self;
    dispatch_after(dispatch_time(DISPATCH_TIME_NOW,seconds*NSEC_PER_SEC),dispatch_get_main_queue(),^{
        SQStudio *owner=weak;
        if (owner.calls[key][@"task"]==task) {
            [owner.calls removeObjectForKey:key]; [task cancel]; [owner reply:seq result:Failure(@"请求超时")];
        }
    });
}
- (void)URLSession:(NSURLSession *)s dataTask:(NSURLSessionDataTask *)task didReceiveData:(NSData *)data {
    if (s!=_session) return;
    NSMutableDictionary *call=_calls[@(task.taskIdentifier)];
    if (!call) return;
    NSMutableData *buffer=call[@"data"];
    if (buffer.length+data.length>2*1024*1024) {
        call[@"oversize"]=@YES; [task cancel]; return;
    }
    [buffer appendData:data];
}
- (void)URLSession:(NSURLSession *)s task:(NSURLSessionTask *)task didCompleteWithError:(NSError *)error {
    NSNumber *key=@(task.taskIdentifier);
    NSDictionary *call=_calls[key];
    if (s!=_session || !call || call[@"task"]!=task) return;
    [_calls removeObjectForKey:key];
    NSInteger http=[(NSHTTPURLResponse *)task.response statusCode];
    NSDictionary *result;
    if (call[@"oversize"]) result=Failure(@"响应超过 2 MB");
    else if (error) result=Failure(error.code==NSURLErrorTimedOut ? @"请求超时" : @"网络或连接异常");
    else if (http<200 || http>=300) result=Failure(http==401 || http==403 ? @"密钥或模型权限不足" :
        http==429 ? @"请求受限或额度不足" : http>=300 && http<400 ? @"已拒绝重定向，请核对地址" : @"服务请求失败");
    else {
        result=Parse([NSJSONSerialization JSONObjectWithData:call[@"data"] options:0 error:NULL],call[@"type"]);
        NSString *auth=[task.originalRequest valueForHTTPHeaderField:@"Authorization"];
        if (auth.length<=7 || Echoes(result,[auth substringFromIndex:7])) result=Failure(@"响应未通过密钥保护检查");
    }
    NSMutableDictionary *safe=[result mutableCopy];
    safe[@"ms"]=@((NSInteger)(-1000*[call[@"start"] timeIntervalSinceNow]));
    safe[@"http"]=@(http);
    [self reply:call[@"seq"] result:safe];
}
- (void)cancelCalls {
    for (NSDictionary *call in _calls.allValues) [call[@"task"] cancel];
    [_calls removeAllObjects];
}
- (void)reset {
    _generation++;
    [self cancelCalls]; [_session invalidateAndCancel]; _session=nil;
    _checking=NO;
}
// Persist results outside the dashboard preferences. The directory is per
// configuration and excluded from backup. All reads and evictions are serialized.
- (void)history:(NSDictionary *)request {
    NSString *uid=request[@"id"], *action=request[@"action"];
    NSUInteger generation=_generation;
    [_disk addOperationWithBlock:^{
        NSFileManager *fm=NSFileManager.defaultManager;
        NSURL *folder=[[[fm URLsForDirectory:NSApplicationSupportDirectory inDomains:NSUserDomainMask].firstObject
            URLByAppendingPathComponent:@"AI" isDirectory:YES] URLByAppendingPathComponent:uid isDirectory:YES];
        BOOL ok=[fm createDirectoryAtURL:folder withIntermediateDirectories:YES attributes:nil error:NULL];
        [folder setResourceValue:@YES forKey:NSURLIsExcludedFromBackupKey error:NULL];
        if (ok && [action isEqual:@"add"]) {
            NSData *content=[NSJSONSerialization dataWithJSONObject:request[@"entry"] options:0 error:NULL];
            NSString *file=[NSString stringWithFormat:@"%019llu-%@.json",
                (unsigned long long)(NSDate.date.timeIntervalSince1970*1000000),NSUUID.UUID.UUIDString];
            ok=content && [content writeToURL:[folder URLByAppendingPathComponent:file]
                options:NSDataWritingAtomic|NSDataWritingFileProtectionComplete error:NULL];
        }
        NSArray *names=[[fm contentsOfDirectoryAtPath:folder.path error:NULL] sortedArrayUsingSelector:@selector(compare:)];
        if (!names) ok=NO;
        NSMutableArray *items=[NSMutableArray array];
        NSUInteger count=0;
        for (NSString *name in names.reverseObjectEnumerator) {
            if (![name hasSuffix:@".json"]) continue;
            NSURL *file=[folder URLByAppendingPathComponent:name];
            if ([action isEqual:@"clear"] || ++count>100) {
                if (![fm removeItemAtURL:file error:NULL]) ok=NO;
            } else if ([action isEqual:@"read"]) {
                NSData *raw=[NSData dataWithContentsOfURL:file];
                id entry=raw?[NSJSONSerialization JSONObjectWithData:raw options:0 error:NULL]:nil;
                if ([entry isKindOfClass:NSDictionary.class]) [items addObject:entry];
                else ok=NO;
            }
        }
        [NSOperationQueue.mainQueue addOperationWithBlock:^{
            if (generation == self.generation) self.notify(@{@"op":@"aiRecords",@"seq":request[@"seq"],
                                                            @"ok":@(ok),@"items":items});
        }];
    }];
}
- (void)releases {
    if (_checking) return;
    _checking=YES;
    self.notify(@{@"op":@"release",@"message":@"正在检查 GitHub 上的 iOS 测试版…"});
    NSURL *url=[NSURL URLWithString:@"https://api.github.com/repos/DALAODAN123/shiqian/releases?per_page=50"];
    NSMutableURLRequest *r=[NSMutableURLRequest requestWithURL:url];
    [r setValue:@"Shiqian-iOS" forHTTPHeaderField:@"User-Agent"];
    r.timeoutInterval=15;
    NSUInteger generation=_generation;
    [[self.client dataTaskWithRequest:r completionHandler:^(NSData *bytes, NSURLResponse *response, NSError *err){
        if (generation!=self.generation) return;
        self.checking=NO;
        NSString *tag=@"", *note=@"检查失败，点此重试";
        if (!err && [(NSHTTPURLResponse *)response statusCode]==200 && bytes.length && bytes.length < 2097152) {
            id payload = [NSJSONSerialization JSONObjectWithData:bytes options:0 error:NULL];
            for (id item in List(payload)) {
                if (![item isKindOfClass:NSDictionary.class] || ![item[@"draft"] isEqual:@NO] ||
                    ![item[@"prerelease"] isEqual:@YES]) continue;
                NSString *name=TextValue(item[@"tag_name"]);
                if ([name rangeOfString:@"^ios-v[0-9]+\\.[0-9]+\\.[0-9]+-beta\\.[0-9]+$"
                      options:NSRegularExpressionSearch].location == NSNotFound) continue;
                if ([name compare:tag options:NSNumericSearch] == NSOrderedDescending) tag=name;
            }
            BOOL newer=[tag compare:@"ios-v1.4.1-beta.1" options:NSNumericSearch] == NSOrderedDescending;
            note=!tag.length ? @"暂无 iOS 测试版" : newer ? @"发现新版，点顶部查看发布说明" : @"已是最新测试版 · 点顶部查看说明";
        }
        self.releasePage=tag.length?[NSURL URLWithString:[@"https://github.com/DALAODAN123/shiqian/releases/tag/" stringByAppendingString:tag]]:nil;
        self.notify(@{@"op":@"release",@"message":note,@"tag":tag});
    }] resume];
}
- (void)handle:(NSDictionary *)d owner:(UIViewController *)owner {
    NSString *op=d[@"op"];
    if ([op isEqual:@"iosCheck"]) { [self releases]; return; }
    if ([op isEqual:@"iosRelease"] && _releasePage) {
        [UIApplication.sharedApplication openURL:_releasePage options:@{} completionHandler:nil]; return;
    }
    if ([op isEqual:@"aiCancel"]) { [self cancelCalls]; return; }
    if ([op isEqual:@"aiRequest"]) { [self start:d[@"spec"]]; return; }
    NSString *uid=TextValue(d[@"id"]);
    if (!ValidID(uid)) return;
    if ([op isEqual:@"aiSet"]) [self edit:uid base:TextValue(d[@"base"]) owner:owner];
    if ([op isEqual:@"aiHistory"]) [self history:d];
    if ([op isEqual:@"aiForget"]) {
        OSStatus code=SecItemDelete((__bridge CFDictionaryRef)Key(uid));
        [self remember:uid base:nil];
        if (code!=errSecSuccess && code!=errSecItemNotFound)
            self.notify(@{@"op":@"aiError",@"message":@"已停用密钥，钥匙串删除未成功"});
    }
}
@end
