package com.nexaops.backend.documents;

public interface DocumentOriginalStore {
    void put(String key, String contentType, byte[] content);
    byte[] read(String key);
    void delete(String key);
}
