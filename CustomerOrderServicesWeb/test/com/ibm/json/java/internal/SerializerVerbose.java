package com.ibm.json.java.internal;

import java.io.Writer;

/** Test-only stand-in, see {@link Serializer}. */
public class SerializerVerbose extends Serializer {
    public SerializerVerbose(Writer writer) {
        super(writer);
    }
}
