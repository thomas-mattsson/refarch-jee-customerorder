package com.ibm.json.java.internal;

import java.io.IOException;
import java.io.Writer;

import com.ibm.json.java.JSONObject;

/**
 * Test-only stand-in. The artifact com.ibm.websphere.appserver.api.json is an API jar without these classes (they
 * exist on the server), but the JVM verifier needs them to load JSONObject. Serialisation is not exercised by tests.
 */
public class Serializer {
    public Serializer(Writer writer) {
    }

    public Serializer writeObject(JSONObject object) throws IOException {
        return this;
    }

    public void flush() throws IOException {
    }
}
