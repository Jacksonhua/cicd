package com.local.cicd.git;

import java.nio.file.Path;

public record CloneResult(Path workspace, String commitSha, String commitSubject,
                          String pomVersion) {
}
