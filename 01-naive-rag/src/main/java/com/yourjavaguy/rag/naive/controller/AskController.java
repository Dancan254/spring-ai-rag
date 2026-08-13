package com.yourjavaguy.rag.naive.controller;

import com.yourjavaguy.rag.naive.dto.AskRequest;
import com.yourjavaguy.rag.naive.dto.AskResponse;
import com.yourjavaguy.rag.naive.service.NaiveRagService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class AskController {

    private final NaiveRagService naiveRagService;

    public AskController(NaiveRagService naiveRagService) {
        this.naiveRagService = naiveRagService;
    }

    @PostMapping("/ask")
    ResponseEntity<AskResponse> ask(@Valid @RequestBody AskRequest request) {
        return ResponseEntity.status(HttpStatus.OK).body(naiveRagService.ask(request.question()));
    }
}
