package com.yourjavaguy.rag.naive.controller;

import com.yourjavaguy.rag.naive.dto.UploadResponse;
import com.yourjavaguy.rag.naive.exception.DocumentUploadFailedException;
import com.yourjavaguy.rag.naive.service.DocumentUploadService;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;

@RestController
public class DocumentController {

    private final DocumentUploadService documentUploadService;

    public DocumentController(DocumentUploadService documentUploadService) {
        this.documentUploadService = documentUploadService;
    }

    @PostMapping(path = "/documents", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    ResponseEntity<UploadResponse> upload(@RequestParam("file") MultipartFile file) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(documentUploadService.upload(file.getOriginalFilename(), readBytes(file)));
    }

    // The service takes bytes rather than a MultipartFile so the HTTP type stops at this layer.
    private static byte[] readBytes(MultipartFile file) {
        try {
            return file.getBytes();
        }
        catch (IOException exception) {
            throw new DocumentUploadFailedException("Could not read the uploaded file.", exception);
        }
    }
}
