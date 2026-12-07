package io.github.xleaptic;

import org.junit.Test;
import static org.junit.Assert.*;

public class AssistantProfileTest {
    @Test public void serializesMultipleModelFieldsWithoutCredentials() throws Exception {
        AssistantProfile value = new AssistantProfile("id-1", "Kimi",
                "https://api.moonshot.cn/v1/chat/completions", "kimi-k3.1-pro");
        AssistantProfile restored = AssistantProfile.from(value.json());
        assertNotNull(restored);
        assertEquals(value.id, restored.id);
        assertEquals(value.name, restored.name);
        assertEquals(value.endpoint, restored.endpoint);
        assertEquals(value.model, restored.model);
        assertFalse(value.json().toString().contains("api_key"));
    }

    @Test public void rejectsIncompleteProfile() {
        assertNull(AssistantProfile.from(new org.json.JSONObject()));
    }
}
