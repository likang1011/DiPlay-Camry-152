package com.shilapi.xcertplay.pioneer;

import org.json.JSONObject;

/**
 * Safety-restricted stub for APPLICATIONS root IPC.
 * Camry policy forbids silently disabling factory OEM apps (EOM manual, FengYunYX, AMap).
 */
final class PioneerRootApplications {
    private PioneerRootApplications() {}

    static JSONObject handle(JSONObject payload, Object owner) throws Exception {
        JSONObject out = new JSONObject();
        out.put("ok", false);
        out.put("detail", "factory-app-disable-forbidden-by-camry-policy");
        return out;
    }
}
