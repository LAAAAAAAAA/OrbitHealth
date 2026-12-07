package io.github.xleaptic;

import org.json.JSONException;
import org.json.JSONObject;

final class AssistantProfile {
    final String id, name, endpoint, model;

    AssistantProfile(String id, String name, String endpoint, String model) {
        this.id = id; this.name = name; this.endpoint = endpoint; this.model = model;
    }

    JSONObject json() throws JSONException {
        return new JSONObject().put("id", id).put("name", name).put("endpoint", endpoint).put("model", model);
    }

    static AssistantProfile from(JSONObject value) {
        String id = value.optString("id").trim(), name = value.optString("name").trim();
        String endpoint = value.optString("endpoint").trim(), model = value.optString("model").trim();
        if (id.isEmpty() || name.isEmpty() || endpoint.isEmpty() || model.isEmpty()) return null;
        return new AssistantProfile(id, name, endpoint, model);
    }
}
