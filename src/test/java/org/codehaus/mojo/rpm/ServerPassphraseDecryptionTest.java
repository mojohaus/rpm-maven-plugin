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

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;

import org.apache.maven.plugin.MojoFailureException;
import org.apache.maven.settings.Server;
import org.apache.maven.settings.Settings;
import org.codehaus.plexus.ContainerConfiguration;
import org.codehaus.plexus.DefaultContainerConfiguration;
import org.codehaus.plexus.DefaultPlexusContainer;
import org.codehaus.plexus.PlexusConstants;
import org.codehaus.plexus.PlexusContainer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.sonatype.plexus.components.cipher.DefaultPlexusCipher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The gpg passphrase of a server in the settings is decrypted with the master password of
 * {@code settings-security.xml}, through the components Maven provides, in a real Plexus container.
 */
class ServerPassphraseDecryptionTest {

    private static final String MASTER_PASSWORD = "master-secret";

    private static final String PASSPHRASE = "gpg-secret";

    @TempDir
    Path tempDir;

    private String previousSecurityLocation;

    private PlexusContainer container;

    @BeforeEach
    void setUp() throws Exception {
        String encryptedMaster = new DefaultPlexusCipher().encryptAndDecorate(MASTER_PASSWORD, "settings.security");
        Path securityFile = tempDir.resolve("settings-security.xml");
        Files.write(
                securityFile,
                ("<settingsSecurity><master>" + encryptedMaster + "</master></settingsSecurity>")
                        .getBytes(StandardCharsets.UTF_8));
        previousSecurityLocation = System.setProperty("settings.security", securityFile.toString());

        ContainerConfiguration configuration = new DefaultContainerConfiguration()
                .setClassPathScanning(PlexusConstants.SCANNING_INDEX)
                .setAutoWiring(true);
        DefaultPlexusContainer plexus = new DefaultPlexusContainer(configuration);
        plexus.addPlexusInjector(Collections.emptyList(), binder -> binder.bind(RPMMojo.class));
        container = plexus;
    }

    @AfterEach
    void tearDown() {
        if (container != null) {
            container.dispose();
        }
        if (previousSecurityLocation == null) {
            System.clearProperty("settings.security");
        } else {
            System.setProperty("settings.security", previousSecurityLocation);
        }
    }

    @Test
    void encryptedPassphraseIsDecrypted() throws Exception {
        String encrypted = new DefaultPlexusCipher().encryptAndDecorate(PASSPHRASE, MASTER_PASSWORD);

        assertEquals(PASSPHRASE, loadPassphrase(encrypted));
    }

    @Test
    void plainPassphraseIsKept() throws Exception {
        assertEquals("plain", loadPassphrase("plain"));
    }

    @Test
    void passphraseEncryptedWithAnotherMasterFails() throws Exception {
        String encryptedWithAnotherMaster = new DefaultPlexusCipher().encryptAndDecorate(PASSPHRASE, "other");

        assertThrows(MojoFailureException.class, () -> loadPassphrase(encryptedWithAnotherMaster));
    }

    @Test
    void serverWithoutPassphraseLeavesItUnset() throws Exception {
        assertNull(loadPassphrase(null));
    }

    private String loadPassphrase(String serverPassphrase) throws Exception {
        Server server = new Server();
        server.setId("gpg.passphrase");
        server.setPassphrase(serverPassphrase);
        Settings settings = new Settings();
        settings.addServer(server);

        RPMMojo mojo = container.lookup(RPMMojo.class);
        set(mojo, "settings", settings);
        set(mojo, "passphraseServerId", "gpg.passphrase");

        mojo.loadGpgPassphrase();

        Passphrase passphrase = mojo.getKeyPassphrase();
        return passphrase == null ? null : new String(passphrase.toCharArray());
    }

    private static void set(Object target, String name, Object value) throws Exception {
        Field field = AbstractRPMMojo.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}
