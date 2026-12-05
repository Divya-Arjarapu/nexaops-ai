package com.nexaops.backend.documents;

import com.azure.core.util.BinaryData;
import com.azure.identity.DefaultAzureCredentialBuilder;
import com.azure.storage.blob.BlobClient;
import com.azure.storage.blob.BlobContainerClient;
import com.azure.storage.blob.BlobServiceClientBuilder;
import com.azure.storage.blob.models.BlobHttpHeaders;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "nexaops.documents.storage-type", havingValue = "azure")
public class AzureBlobDocumentOriginalStore implements DocumentOriginalStore {

    private final BlobContainerClient container;

    public AzureBlobDocumentOriginalStore(
            @Value("${nexaops.documents.azure-endpoint:}") String endpoint,
            @Value("${nexaops.documents.azure-container:}") String containerName
    ) {
        if (endpoint.isBlank() || containerName.isBlank()) {
            throw new IllegalStateException("Azure Blob Storage endpoint and container must be configured.");
        }
        this.container = new BlobServiceClientBuilder()
                .endpoint(endpoint)
                .credential(new DefaultAzureCredentialBuilder().build())
                .buildClient()
                .getBlobContainerClient(containerName);
    }

    @Override
    public void put(String key, String contentType, byte[] content) {
        try {
            BlobClient blob = container.getBlobClient(validateKey(key));
            blob.upload(BinaryData.fromBytes(content), true);
            blob.setHttpHeaders(new BlobHttpHeaders().setContentType(contentType));
        } catch (RuntimeException exception) {
            throw new DocumentStorageException("The original document could not be stored in object storage.", exception);
        }
    }

    @Override
    public byte[] read(String key) {
        try {
            return container.getBlobClient(validateKey(key)).downloadContent().toBytes();
        } catch (RuntimeException exception) {
            throw new DocumentStorageException("The stored original document could not be read from object storage.", exception);
        }
    }

    @Override
    public void delete(String key) {
        try {
            container.getBlobClient(validateKey(key)).deleteIfExists();
        } catch (RuntimeException exception) {
            throw new DocumentStorageException("The stored original document could not be removed from object storage.", exception);
        }
    }

    private static String validateKey(String key) {
        if (key == null || !key.matches("[0-9a-fA-F-]{36}/[0-9a-f]{64}")) {
            throw new DocumentStorageException("The original document storage key is invalid.");
        }
        return key;
    }
}
