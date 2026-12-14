import org.openleaf.reader.core.AiRouter;
import org.openleaf.reader.core.AiService;

public class AiRouterTest {
    private static void require(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    public static void main(String[] args) {
        AiService.Request outlineReq = new AiService.Request(
                AiService.Capability.OUTLINE, "book-1", "第一章", "ch0",
                "第一章\n窗外下着细雨。灯火映在书页上，让人安静下来。", "", "", null);
        AiService.Request translateReq = new AiService.Request(
                AiService.Capability.TRANSLATE, "book-1", "第一章", "ch0",
                "Hello world.", "en", "zh", null);

        // 1. 离线模式：OUTLINE 直接产出本地提纲；TRANSLATE 明确失败且不伪装成功
        AiService.Result offlineOutline = AiRouter.route(outlineReq, AiRouter.Availability.offlineOnly(), null, null);
        require(offlineOutline.ok && offlineOutline.mode == AiService.Mode.RULE, "offline outline should succeed via RULE");
        require(offlineOutline.text.contains("窗外下着细雨"), "offline outline should contain real excerpt");
        require(!offlineOutline.degradedReason.isEmpty(), "degradedReason should be non-empty");

        AiService.Result offlineTrans = AiRouter.route(translateReq, AiRouter.Availability.offlineOnly(), null, null);
        require(!offlineTrans.ok && offlineTrans.mode == AiService.Mode.RULE, "offline translate must fail");
        require(offlineTrans.failure == AiService.FailureKind.CAPABILITY_UNSUPPORTED, "failure kind");

        // 2. LOCAL 优先于 CLOUD；LOCAL 失败时降级到 RULE
        AiRouter.Availability both = new AiRouter.Availability(true, true, true, true, true);
        require(AiRouter.selectMode(both) == AiService.Mode.LOCAL, "LOCAL must precede CLOUD");

        AiService okLocal = r -> AiService.Result.success(AiService.Mode.LOCAL, "本地模型输出", "", "");
        AiService failLocal = r -> AiService.Result.fail(AiService.Mode.LOCAL, AiService.FailureKind.TIMEOUT, "超时");
        AiService okCloud = r -> AiService.Result.success(AiService.Mode.CLOUD, "云端输出", "", "");

        AiService.Result localOk = AiRouter.route(translateReq, both, okLocal, okCloud);
        require(localOk.ok && localOk.mode == AiService.Mode.LOCAL && "本地模型输出".equals(localOk.text), "local ok");

        AiService.Result localDegraded = AiRouter.route(outlineReq, both, failLocal, okCloud);
        require(localDegraded.ok && localDegraded.mode == AiService.Mode.RULE, "failed local outline degrades to RULE");
        require(localDegraded.degradedReason.contains("TIMEOUT"), "degraded reason records TIMEOUT");

        // 3. CLOUD 必须满足 enabled + key + userConsented
        AiRouter.Availability cloudNoConsent = new AiRouter.Availability(false, false, true, true, false);
        require(AiRouter.selectMode(cloudNoConsent) == AiService.Mode.RULE, "no consent must not select CLOUD");
        AiRouter.Availability cloudOk = new AiRouter.Availability(false, false, true, true, true);
        AiService.Result cloudRes = AiRouter.route(translateReq, cloudOk, null, okCloud);
        require(cloudRes.ok && cloudRes.mode == AiService.Mode.CLOUD && "云端输出".equals(cloudRes.text), "cloud ok");

        // 4. API Key 脱敏
        require("".equals(AiRouter.maskApiKey(null)), "null key");
        require("****".equals(AiRouter.maskApiKey("123456")), "short key");
        require("sk-****abcd".equals(AiRouter.maskApiKey("sk-1234567890abcd")), "sk- key mask");

        System.out.println("PASS AiService & AiRouter offline degradation & key masking");
    }
}
