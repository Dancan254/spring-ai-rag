package com.yourjavaguy.rag.naive.controller;

import com.yourjavaguy.rag.retrieval.metrics.RetrievalReport;
import com.yourjavaguy.rag.retrieval.metrics.ReportPrinter;
import com.yourjavaguy.rag.naive.service.NaiveRagService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class EvaluateController {

    private static final Logger log = LoggerFactory.getLogger(EvaluateController.class);

    private final NaiveRagService naiveRagService;

    public EvaluateController(NaiveRagService naiveRagService) {
        this.naiveRagService = naiveRagService;
    }

    @PostMapping("/evaluate")
    ResponseEntity<RetrievalReport> evaluate() {
        RetrievalReport report = naiveRagService.evaluate();
        log.info("Evaluation complete:\n{}", ReportPrinter.render(report));
        return ResponseEntity.status(HttpStatus.OK).body(report);
    }
}
