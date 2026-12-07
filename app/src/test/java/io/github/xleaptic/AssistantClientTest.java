package io.github.xleaptic;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;

public class AssistantClientTest {
    @Test public void requiresWellFormedHttpsEndpoint() throws Exception {
        assertEquals("api.moonshot.cn", AssistantClient.requireHttps(
                "https://api.moonshot.cn/v1/chat/completions").getHost());
        assertThrows(java.io.IOException.class, () -> AssistantClient.requireHttps("http://example.com/v1"));
        assertThrows(java.io.IOException.class, () -> AssistantClient.requireHttps("not a url"));
    }


    @Test public void readsResponsesApiText() throws Exception {
        JSONObject response = new JSONObject().put("output", new JSONArray()
                .put(new JSONObject().put("type", "reasoning"))
                .put(new JSONObject().put("type", "message").put("content", new JSONArray()
                        .put(new JSONObject().put("type", "output_text").put("text", "健康报告")))));
        assertEquals("健康报告", AssistantClient.extractResponsesContent(response));
    }
    @Test public void networkFailuresHaveActionableMessages() {
        assertEquals("模型响应超时，请稍后重试",
                AssistantClient.friendlyError(new java.net.SocketTimeoutException()));
        assertEquals("无法连接服务，请检查手机网络或接口域名",
                AssistantClient.friendlyError(new java.net.UnknownHostException()));
    }
    @Test public void readsStandardAndMultipartAssistantReplies() throws Exception {
        JSONObject standard = new JSONObject().put("choices", new JSONArray().put(new JSONObject()
                .put("message", new JSONObject().put("content", "健康简报"))));
        assertEquals("健康简报", AssistantClient.extractContent(standard));
        JSONObject multipart = new JSONObject().put("choices", new JSONArray().put(new JSONObject()
                .put("message", new JSONObject().put("content", new JSONArray()
                        .put(new JSONObject().put("text", "第一部分"))
                        .put(new JSONObject().put("text", "第二部分"))))));
        assertEquals("第一部分第二部分", AssistantClient.extractContent(multipart));
    }

    @Test public void questionAndSnapshotShareTheSameModelPrompt() throws Exception {
        JSONObject snapshot = new JSONObject().put("date", "2026-12-07")
                .put("ring", new JSONObject().put("sleep_seconds", 30720));
        String prompt = AssistantClient.userContent(snapshot, "  我的深睡够吗？  ");
        assertTrue(prompt.contains("用户本次想重点了解的问题"));
        assertTrue(prompt.contains("我的深睡够吗？"));
        assertFalse(prompt.contains("  我的深睡够吗？  "));
        assertTrue(prompt.contains("\"sleep_seconds\":30720"));
        assertTrue(prompt.indexOf("我的深睡够吗？") < prompt.indexOf("健康数据（JSON）"));
    }

    @Test public void blankQuestionStillRequestsGeneralReport() throws Exception {
        String prompt = AssistantClient.userContent(new JSONObject().put("date", "2026-12-07"), "  ");
        assertTrue(prompt.contains("整体健康报告"));
        assertFalse(prompt.contains("用户本次想重点了解的问题"));
        assertTrue(prompt.contains("\"date\":\"2026-12-07\""));
    }
}
