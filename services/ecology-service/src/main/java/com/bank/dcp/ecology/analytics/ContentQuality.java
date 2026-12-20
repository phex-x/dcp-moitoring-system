package com.bank.dcp.ecology.analytics;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;

record ContentQuality(long total, long invalid, long empty, long anomalous) {
    static ContentQuality evaluate(byte[] bytes) {
        long total = 0, invalid = 0, empty = 0, anomalous = 0;
        for (int start = 0; start < bytes.length;) {
            int end = start;
            while (end < bytes.length && bytes[end] != '\n') end++;
            int length = end - start;
            if (end < bytes.length && length > 0 && bytes[end - 1] == '\r') length--;
            total++;
            try {
                String line = StandardCharsets.UTF_8.newDecoder()
                        .decode(ByteBuffer.wrap(bytes, start, length)).toString();
                boolean blank = line.isBlank();
                boolean anomaly = line.codePointCount(0, line.length()) > 4096
                        || line.codePoints().anyMatch(c -> c != '\t' && Character.isISOControl(c));
                if (blank) empty++;
                if (anomaly) anomalous++;
                if (blank || anomaly) invalid++;
            } catch (CharacterCodingException ex) {
                invalid++;
            }
            start = end + 1;
        }
        return new ContentQuality(total, invalid, empty, anomalous);
    }

    ContentQuality plus(ContentQuality other) {
        return new ContentQuality(total + other.total, invalid + other.invalid, empty + other.empty, anomalous + other.anomalous);
    }

    static void put(ObjectNode node, ContentQuality value) {
        if (value == null) {
            for (String field : java.util.List.of("totalRecords", "invalidRecordCount", "emptyRecordCount", "anomalousRecordCount"))
                node.putNull(field);
        } else {
            node.put("totalRecords", value.total).put("invalidRecordCount", value.invalid)
                    .put("emptyRecordCount", value.empty).put("anomalousRecordCount", value.anomalous);
        }
    }
}
