#pragma once
#import <UIKit/UIKit.h>
#import <WebKit/WebKit.h>
#import <Security/Security.h>
#import <QuartzCore/QuartzCore.h>

static inline BOOL SQAgent(NSString *url) {
    return [url isEqualToString:@"https://agentrouter.org/login"] ||
           [url isEqualToString:@"https://ps.air-outer.com/login"];
}
static inline NSString *SQOrigin(NSString *page) {
    return [page isEqualToString:@"https://agentrouter.org/login"] ?
        @"https://agentrouter.org" : @"https://ps.air-outer.com";
}

@interface SQAccount : NSObject <NSURLSessionTaskDelegate>
@property(nonatomic,copy) void (^notify)(NSDictionary *);
- (NSDictionary *)state;
- (void)configure:(NSString *)page owner:(UIViewController *)owner;
- (void)forget:(NSString *)page;
- (void)login:(NSString *)page number:(NSNumber *)number;
- (void)cancel:(NSNumber *)number;
@end

@interface SQStudio : NSObject <NSURLSessionDataDelegate>
@property(nonatomic,copy) void (^notify)(NSDictionary *);
- (NSDictionary *)keyBases;
- (void)handle:(NSDictionary *)message owner:(UIViewController *)owner;
- (void)reset;
@end
