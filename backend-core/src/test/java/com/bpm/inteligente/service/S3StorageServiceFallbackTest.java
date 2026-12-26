package com.bpm.inteligente.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class S3StorageServiceFallbackTest {

    @Mock private S3Client s3Client;
    @Mock private S3Presigner s3Presigner;

    @Test
    void uploadDownloadAndDeleteFallBackCleanlyWhenS3Returns403() {
        S3StorageService storage = new S3StorageService(s3Client, s3Presigner);
        ReflectionTestUtils.setField(storage, "accessKey", "TEST_INVALID_ACCESS_KEY_ID");
        ReflectionTestUtils.setField(storage, "bucketName", "bucket-bpm-docs-diego");
        ReflectionTestUtils.setField(storage, "region", "us-east-2");

        when(s3Client.putObject(any(PutObjectRequest.class), any(RequestBody.class)))
                .thenThrow(S3Exception.builder().statusCode(403).message("InvalidAccessKeyId").build());
        when(s3Client.getObjectAsBytes(any(GetObjectRequest.class)))
                .thenThrow(S3Exception.builder().statusCode(403).message("InvalidAccessKeyId").build());

        String key = "tenants/test/onlyoffice/v1_fallback_test.docx";
        byte[] content = "PK-OOXML-TEST-CONTENT".getBytes(StandardCharsets.UTF_8);

        String savedKey = storage.uploadFile(key, content, "application/vnd.openxmlformats-officedocument.wordprocessingml.document");
        assertEquals(key, savedKey);
        assertTrue(storage.existsInFallback(key));
        assertTrue(storage.objectExists(key));

        byte[] readBack = storage.downloadFile(key);
        assertArrayEquals(content, readBack);

        storage.deleteFile(key);
        assertFalse(storage.existsInFallback(key));
    }

    @Test
    void mockModeUploadAndDownloadRoundTripPersistsAndDeletesCleanly() {
        S3StorageService storage = new S3StorageService(s3Client, s3Presigner);
        ReflectionTestUtils.setField(storage, "accessKey", "");
        ReflectionTestUtils.setField(storage, "bucketName", "bucket-bpm-docs-diego");
        ReflectionTestUtils.setField(storage, "region", "us-east-2");

        assertTrue(storage.isMockMode());
        String key = "tenants/test_mock/onlyoffice/roundtrip_" + System.nanoTime() + ".txt";
        byte[] content = "MOCK-S3-ROUNDTRIP-DATA".getBytes(StandardCharsets.UTF_8);

        try {
            String savedKey = storage.uploadFile(key, content, "text/plain");
            assertEquals(key, savedKey);
            assertTrue(storage.objectExists(key));
            assertArrayEquals(content, storage.downloadFile(key));
        } finally {
            storage.deleteFile(key);
        }
        assertFalse(storage.objectExists(key));
    }
}
