package org.codehaus.mojo.rpm;

/*
 * Copyright MojoHaus and Contributors
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FileHelperTest {

    @TempDir
    Path tmp;

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "C:\\foo\\bar|/cygdrive/C/foo/bar",
                "/usr/lib|/usr/lib",
                "C:|C:",
                "ab:c|ab:c",
                "a:b:c|a:b:c",
                "/a:b|/a:b",
                ":a:b|/cygdrive/ab",
                "a:b:|/cygdrive/ab"
            })
    void toUnixPathMatchesTheCygwinConvention(String path, String expected) {
        assertEquals(expected, FileHelper.toUnixPath(path));
    }

    @Test
    void copyFileCreatesParentsAndReplacesTarget() throws IOException {
        Path source = Files.write(tmp.resolve("a.rpm"), "new".getBytes(StandardCharsets.UTF_8));
        Path target = tmp.resolve("out/deep/a.rpm");
        Files.createDirectories(target.getParent());
        Files.write(target, "old content".getBytes(StandardCharsets.UTF_8));

        FileHelper.copyFile(source.toFile(), target.toFile());
        assertEquals("new", new String(Files.readAllBytes(target), StandardCharsets.UTF_8));

        Path created = tmp.resolve("x/y/b.rpm");
        FileHelper.copyFile(source.toFile(), created.toFile());
        assertTrue(Files.isRegularFile(created));
    }

    @Test
    void copyFileFailsForMissingSource() {
        assertThrows(
                IOException.class,
                () -> FileHelper.copyFile(
                        tmp.resolve("missing").toFile(), tmp.resolve("t").toFile()));
    }

    @Test
    void cleanDirectoryEmptiesButKeepsTheDirectory() throws IOException {
        File dir = Files.createDirectories(tmp.resolve("work")).toFile();
        Files.write(tmp.resolve("work/top.txt"), new byte[0]);
        Files.createDirectories(tmp.resolve("work/sub/inner"));
        Files.write(tmp.resolve("work/sub/inner/f.txt"), new byte[0]);

        FileHelper.cleanDirectory(dir);

        assertTrue(dir.isDirectory());
        String[] left = dir.list();
        assertEquals(0, left == null ? -1 : left.length);
    }

    @Test
    void cleanDirectoryDoesNotFollowSymbolicLinks() throws IOException {
        Path outside = Files.createDirectories(tmp.resolve("outside"));
        Path keep = Files.write(outside.resolve("keep.txt"), new byte[0]);
        Path dir = Files.createDirectories(tmp.resolve("work"));
        try {
            Files.createSymbolicLink(dir.resolve("link"), outside);
        } catch (UnsupportedOperationException | IOException e) {
            return; // no symbolic links on this file system
        }

        FileHelper.cleanDirectory(dir.toFile());

        assertFalse(Files.exists(dir.resolve("link"), LinkOption.NOFOLLOW_LINKS));
        assertTrue(Files.exists(keep));
    }
}
