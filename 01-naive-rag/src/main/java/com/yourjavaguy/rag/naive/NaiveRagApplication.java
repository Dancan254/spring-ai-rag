package com.yourjavaguy.rag.naive;

import com.yourjavaguy.rag.naive.config.RequiredEnvironment;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class NaiveRagApplication {

    public static void main(String[] args) {
        SpringApplication application = new SpringApplication(NaiveRagApplication.class);
        application.addListeners(new RequiredEnvironment());
        application.run(args);
    }
}
