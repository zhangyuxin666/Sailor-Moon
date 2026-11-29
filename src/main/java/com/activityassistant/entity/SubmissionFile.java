package com.activityassistant.entity;

/** File metadata selected from file_assets when serving a todo submission. */
public record SubmissionFile(String storageKey, String originalFilename, String contentType) {}
