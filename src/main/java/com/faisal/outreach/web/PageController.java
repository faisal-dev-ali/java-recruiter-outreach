package com.faisal.outreach.web;

import java.net.URI;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Old bookmarks to /ui land on the new UI. */
@RestController
public class PageController {

    @GetMapping("/ui")
    public ResponseEntity<Void> ui() {
        // Relative, so it keeps the context path and any proxy prefix.
        return ResponseEntity.status(302).location(URI.create("./")).build();
    }
}
