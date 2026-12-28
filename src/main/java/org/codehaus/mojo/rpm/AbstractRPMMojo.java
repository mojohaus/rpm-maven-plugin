package org.codehaus.mojo.rpm;

/*
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements.  See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership.  The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 *
 *   http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */

import javax.inject.Inject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.IOException;
import java.io.PrintWriter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.maven.artifact.Artifact;
import org.apache.maven.execution.MavenSession;
import org.apache.maven.model.Dependency;
import org.apache.maven.plugin.AbstractMojo;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugin.MojoFailureException;
import org.apache.maven.plugin.logging.Log;
import org.apache.maven.plugins.annotations.Parameter;
import org.apache.maven.project.MavenProject;
import org.apache.maven.project.MavenProjectHelper;
import org.apache.maven.project.artifact.ProjectArtifact;
import org.apache.maven.settings.Server;
import org.apache.maven.settings.Settings;
import org.apache.maven.settings.building.SettingsProblem;
import org.apache.maven.settings.crypto.DefaultSettingsDecryptionRequest;
import org.apache.maven.settings.crypto.SettingsDecrypter;
import org.apache.maven.settings.crypto.SettingsDecryptionResult;
import org.apache.maven.shared.filtering.FilterWrapper;
import org.apache.maven.shared.filtering.MavenFileFilter;
import org.apache.maven.shared.filtering.MavenFilteringException;
import org.apache.maven.shared.filtering.MavenResourcesExecution;
import org.codehaus.mojo.rpm.VersionHelper.RPMVersionableMojo;

/**
 * Abstract base class for building RPMs.
 *
 * @author Carlos
 * @author Brett Okken, Cerner Corp.
 */
// Needs to be public, otherwise setters, even public ones, are inaccessible in terms of reflection rules.
public abstract class AbstractRPMMojo extends AbstractMojo implements RPMVersionableMojo {

    /**
     * Creates the mojo with its injected collaborators.
     *
     * @param mavenFileFilter the default file filter
     * @param settingsDecrypter Maven's decrypter for the passphrase of a server
     */
    protected AbstractRPMMojo(MavenFileFilter mavenFileFilter, SettingsDecrypter settingsDecrypter) {
        this.mavenFileFilter = mavenFileFilter;
        this.settingsDecrypter = settingsDecrypter;
    }

    /**
     * The name portion of the output file name.
     */
    @Parameter(required = true, property = "rpm.name", defaultValue = "${project.artifactId}")
    private String name;

    /**
     * The version portion of the RPM file name.
     */
    @Parameter(required = true, alias = "version", property = "rpm.version", defaultValue = "${project.version}")
    private String projversion;

    /**
     * The release portion of the RPM file name.
     * <p>
     * Beginning with 2.0-beta-2, this is an optional parameter. By default, the release will be generated from the
     * modifier portion of the <a href="#projversion">project version</a> using the following rules:
     * <ul>
     * <li>If no modifier exists, the release will be <code>1</code>.</li>
     * <li>If the modifier ends with <i>SNAPSHOT</i>, the timestamp (in UTC) of the build will be appended to end.</li>
     * <li>All instances of <code>'-'</code> in the modifier will be replaced with <code>'_'</code>.</li>
     * <li>If the modifier is numeric and <a href="#numericModifierAsRelease">numericModifierAsRelease</a> is
     * <code>true</code>, it will be used as the release.</li>
     * <li>If a modifier exists, does not end with <i>SNAPSHOT</i>, and is not used as the release, <code>"_1"</code>
     * will be appended to end.</li>
     * </ul>
     * </p>
     */
    @Parameter(property = "rpm.release")
    private String release;

    /**
     * Indicates if an all-numeric modifier of the version, such as the <code>1</code> in <code>1.0.0-1</code>, is
     * used as the release instead of having <code>_1</code> appended to it. With <code>true</code>, version
     * <code>1.0.0-1</code> gives version <code>1.0.0</code> and release <code>1</code>; the default gives release
     * <code>1_1</code>. Only applies if <a href="#release">release</a> is not set.
     *
     * @since 2.5.0
     */
    @Parameter(property = "rpm.numericModifierAsRelease", defaultValue = "false")
    private boolean numericModifierAsRelease;

    /**
     * The stage to build. Default to '-bb' but let users specify for instance '-ba' if they want source rpms as well.
     */
    @Parameter(alias = "rpmbuildStage", property = "rpm.rpmbuild.stage", defaultValue = "-bb")
    private String rpmbuildStage;

    /**
     * Additional arguments for <code>rpmbuild</code>, in the order given and placed just before the spec file name.
     * Use them for options the plugin has no parameter for, such as <code>--rcfile</code>, whose value is a separate
     * argument. The plugin does not check them. The default is no arguments.
     *
     * @since 2.5.0
     */
    @Parameter(property = "rpm.rpmbuildArgs")
    private List<String> rpmbuildArgs;

    /**
     * The target architecture for the rpm. The default value is <i>noarch</i>.
     * <p>
     * For passivity purposes, a value of <code>true</code> or <code>false</code> will indicate whether the <a
     * href="https://codehaus-plexus.github.io/plexus-utils/apidocs/org/codehaus/plexus/util/Os.html#OS_ARCH">architecture</a>
     * of the build machine will be used. Any other value (such as {@code x86_64}) will set the architecture of the rpm
     * to {@code x86_64}.
     * </p>
     * <p>
     * This can also be used in conjunction with <a href="source-params.html#targetArchitecture">Source
     * targetArchitecture</a> to flex the contents of the rpm based on the architecture.
     * </p>
     */
    @Parameter
    private String needarch;

    /**
     * The actual targeted architecture. This will be based on evaluation of {@link #needarch}.
     */
    private String targetArch;

    /**
     * The target os for building the RPM. By default, this will be populated to the lower-case value of the
     * {@code os.name} system property.
     * <p>
     * This can be used in conjunction with <a href="source-params.html#targetOSName">Source targetOSName</a> to flex
     * the contents of the rpm based on operating system.
     * </p>
     *
     * @since 2.0-beta-3
     */
    @Parameter
    private String targetOS;

    /**
     * The target vendor for building the RPM. By default, this will be populated to the result of <i>rpm -E
     * %{_host_vendor}</i>.
     *
     * @since 2.0-beta-3
     */
    @Parameter
    private String targetVendor;

    /**
     * Set to a key name to sign the package using GPG. If <i>keyPassphrase</i> is not also provided, this will require
     * the input of the passphrase at the terminal.
     */
    @Parameter(property = "gpg.keyname")
    private String keyname;

    /**
     * The directory from which gpg will load keyrings. If not specified, gpg will use the value configured for its
     * installation, e.g. <code>~/.gnupg</code> or <code>%APPDATA%/gnupg</code>.
     * @since 2.1.2
     */
    @Parameter(property = "gpg.homedir")
    private File keypath;

    /**
     * The digest algorithm GPG uses to sign the rpm, for example {@code SHA512}. It defines the
     * {@code %_gpg_digest_algo} macro. If not given, the GPG default applies.
     *
     * @since 2.5.0
     */
    @Parameter(property = "gpg.signHashAlgorithm")
    private String signHashAlgorithm;

    /**
     * The passphrase for the <i>keyname</i> to sign the rpm. This utilizes <a href="https://core.tcl-lang.org/expect/">expect</a>
     * and requires that {@code expect} be on the PATH.
     * <p>
     * Note that the data type used is <b>NOT</b> {@code String}.
     *
     * <pre>
     * &lt;configuration&gt;
     *     ...
     *     &lt;keyPassphrase&gt;
     *         &lt;passphrase&gt;<i>password</i>&lt;/passphrase&gt;
     *     &lt;/keyPassphrase&gt;
     * &lt;/configuration&gt;
     * </pre>
     *
     * </p>
     * If not given, look up the value under Maven settings using server id at 'passphraseServerId' configuration.
     *
     * @since 2.0-beta-4
     */
    @Parameter
    private Passphrase keyPassphrase;

    /**
     * The number of seconds <a href="https://core.tcl-lang.org/expect/">expect</a> waits for each prompt while signing the rpm
     * with a <i>keyPassphrase</i>. The default {@code -1} means no timeout.
     *
     * @since 2.5.0
     */
    @Parameter(defaultValue = "-1")
    private int keyExpectTimeout;

    /**
     * Server id to lookup the gpg passphrase under Maven settings. The default value intentionally selected to match
     * with maven-gpg-plugin.
     *
     * @since 2.1.2
     */
    @Parameter(property = "gpg.passphraseServerId", defaultValue = "gpg.passphrase")
    private String passphraseServerId;

    /**
     * The long description of the package.
     */
    @Parameter(property = "rpm.description", defaultValue = "${project.description}")
    private String description;

    /**
     * The one-line description of the package.
     */
    @Parameter(property = "rpm.summary", defaultValue = "${project.name}")
    private String summary;

    /**
     * The one-line license information.
     *
     * @since 2.1-alpha-4
     */
    @Parameter
    private String license;

    /**
     * The distribution containing this package.
     */
    @Parameter
    private String distribution;

    /**
     * The epoch of this package.
     * As defined here: http://www.rpm.org/max-rpm-snapshot/s1-rpm-inside-tags.html
     */
    @Parameter
    private String epoch;

    /**
     * An icon for the package.
     */
    @Parameter
    private File icon;

    /**
     * The vendor supplying the package.
     */
    @Parameter(property = "rpm.vendor", defaultValue = "${project.organization.name}")
    private String vendor;

    /**
     * A URL for the vendor.
     */
    @Parameter(property = "rpm.url", defaultValue = "${project.organization.url}")
    private String url;

    /**
     * The package group for the package. Optional: the <code>Group</code> tag is optional since RPM 4.6 and
     * deprecated in some distributions, such as Fedora. Without a value no <code>Group</code> line is written.
     */
    @Parameter
    private String group;

    /**
     * The name of the person or group creating the package.
     */
    @Parameter(property = "rpm.packager", defaultValue = "${project.organization.name}")
    private String packager;

    /**
     * Automatically add provided shared libraries.
     *
     * @since 2.0-beta-4
     */
    @Parameter(defaultValue = "true")
    private boolean autoProvides;

    /**
     * Automatically add requirements deduced from included shared libraries.
     *
     * @since 2.0-beta-4
     */
    @Parameter(defaultValue = "true")
    private boolean autoRequires;

    /**
     * The list of virtual packages provided by this package.
     */
    @Parameter
    private LinkedHashSet<String> provides;

    /**
     * The list of requirements for this package.
     */
    @Parameter
    private LinkedHashSet<String> requires;

    /**
     * The list of build requirements for this package.
     * @since 2.1.6
     */
    @Parameter
    private LinkedHashSet<String> buildRequires;

    /**
     * The list of requirements for running the pre-installation scriptlet.
     * @since 2.1.6
     */
    @Parameter
    private LinkedHashSet<String> requiresPre;

    /**
     * The list of requirements for running the post install scriptlet.
     * @since 2.1.6
     */
    @Parameter
    private LinkedHashSet<String> requiresPost;

    /**
     * The list of requirements for running the pre-removal scriptlet.
     * @since 2.1.6
     */
    @Parameter
    private LinkedHashSet<String> requiresPreun;

    /**
     * The list of prerequisites for this package.
     *
     * @since 2.0-beta-3
     */
    @Parameter
    private LinkedHashSet<String> prereqs;

    /**
     * The list of obsoletes for this package.
     *
     * @since 2.0-beta-3
     */
    @Parameter
    private LinkedHashSet<String> obsoletes;

    /**
     * The list of conflicts for this package.
     */
    @Parameter
    private LinkedHashSet<String> conflicts;

    /**
     * The list of recommends for this package, written as <code>Recommends</code> tags after the conflicts. Older versions of
     * rpm ignore these tags.
     *
     * @since 2.5.0
     */
    @Parameter
    private LinkedHashSet<String> recommends;

    /**
     * The list of suggests for this package, written as <code>Suggests</code> tags after the conflicts. Older versions of
     * rpm ignore these tags.
     *
     * @since 2.5.0
     */
    @Parameter
    private LinkedHashSet<String> suggests;

    /**
     * The list of supplements for this package, written as <code>Supplements</code> tags after the conflicts. Older versions of
     * rpm ignore these tags.
     *
     * @since 2.5.0
     */
    @Parameter
    private LinkedHashSet<String> supplements;

    /**
     * The list of enhances for this package, written as <code>Enhances</code> tags after the conflicts. Older versions of
     * rpm ignore these tags.
     *
     * @since 2.5.0
     */
    @Parameter
    private LinkedHashSet<String> enhances;

    /**
     * The relocation prefix for this package.
     *
     */
    @Parameter
    private String prefix;

    /**
     * Additional relocation prefixes if needed.
     *
     * @since 2.1-alpha-4
     */
    @Parameter
    private List<String> prefixes;

    /**
     * The area for RPM to use for building the package.<br/>
     * <b>NOTE:</b> The absolute path to the workarea <i>MUST NOT</i> have a space in any of the directory names.
     * <p>
     * Beginning with release 2.0-beta-3, sub-directories will be created within the workarea for each execution of the
     * plugin within a life cycle.<br/>
     * The pattern will be <code>workarea/<i>name[-classifier]</i></code>, not one directory per execution.<br/>
     * The classifier portion is only applicable for the <a href="attached-rpm-mojo.html">attached-rpm</a> goal.
     * Give each <code>attached-rpm</code> execution that builds a package of the same name a distinct classifier.
     * </p>
     */
    @Parameter(defaultValue = "${project.build.directory}/rpm")
    private File workarea;

    /**
     * The list of file <a href="map-params.html">mappings</a>.
     */
    @Parameter
    private List<Mapping> mappings = Collections.emptyList();

    /**
     * The prepare scriptlet;
     *
     * @since 2.0-beta-4
     */
    @Parameter
    private Scriptlet prepareScriptlet;

    /**
     * The pre-installation scriptlet.
     *
     * @since 2.0-beta-4
     */
    @Parameter
    private Scriptlet preinstallScriptlet;

    /**
     * The post install scriptlet.
     *
     * @since 2.0-beta-4
     */
    @Parameter
    private Scriptlet postinstallScriptlet;

    /**
     * The installation scriptlet.
     *
     * @since 2.0-beta-4
     */
    @Parameter
    private Scriptlet installScriptlet;

    /**
     * The pre-removal scriptlet.
     *
     * @since 2.0-beta-4
     */
    @Parameter
    private Scriptlet preremoveScriptlet;

    /**
     * The post-removal scriptlet.
     *
     * @since 2.0-beta-4
     */
    @Parameter
    private Scriptlet postremoveScriptlet;

    /**
     * The verify scriptlet.
     *
     * @since 2.0-beta-4
     */
    @Parameter
    private Scriptlet verifyScriptlet;

    /**
     * The clean scriptlet.
     *
     * @since 2.0-beta-4
     */
    @Parameter
    private Scriptlet cleanScriptlet;

    /**
     * The pretrans scriptlet.
     *
     * @since 2.0-beta-4
     */
    @Parameter
    private Scriptlet pretransScriptlet;

    /**
     * The posttrans script.
     *
     * @since 2.0-beta-4
     */
    @Parameter
    private Scriptlet posttransScriptlet;

    /**
     * The list of triggers to take place on installation of other packages.
     *
     * <pre>
     *  &lt;triggers>
     *      &lt;installTrigger>
     *          &lt;subpackage>optional&lt;/subpackage>
     *          &lt;program>program to execute (if not shell) optional&lt;/program>
     *          &lt;script>actual contents of script - optional&lt;/script>
     *          &lt;scriptFile>location of file containing script, or classpath:resource - optional&lt;/script>
     *          &lt;fileEncoding>character encoding for script file - recommended&lt;/fileEncoding>
     *          &lt;triggers>
     *              &lt;trigger>package/version to trigger on (i.e. jre > 1.5)&lt;/trigger>
     *              ...
     *          &lt;/triggers>
     *      &lt;/installTrigger>
     *      &lt;removeTrigger>
     *          ...
     *      &lt;/removeTrigger>
     *      &lt;postRemoveTrigger>
     *          ...
     *      &lt;/postRemoveTrigger>
     *      ...
     *  &lt;/triggers>
     * </pre>
     *
     * @since 2.0-beta-4
     * @see BaseTrigger
     */
    @Parameter
    private List<BaseTrigger> triggers;

    /**
     * Filters (property files) to include during the interpolation of the pom.xml.
     *
     * @since 2.0
     */
    @Parameter
    private List<String> filters;

    /**
     * Expression preceded with the String won't be interpolated \${foo} will be replaced with ${foo}
     *
     * @since 2.0
     */
    @Parameter(property = "maven.rpm.escapeString")
    private String escapeString;

    /**
     * @since 2.0
     */
    @Parameter(defaultValue = "${session}", readonly = true, required = true)
    private MavenSession session;

    /**
     * @since 2.1-alpha-4
     */
    @Parameter(required = true, readonly = true, property = "project.build.sourceEncoding")
    private String sourceEncoding;

    /**
     * The primary project artifact.
     */
    @Parameter(required = true, readonly = true, property = "project.artifact")
    private Artifact artifact;

    /**
     * Auxillary project artifacts.
     */
    @Parameter(required = true, readonly = true, property = "project.attachedArtifacts")
    private List<Artifact> attachedArtifacts;

    @Parameter(defaultValue = "${project}", readonly = true, required = true)
    protected MavenProject project;

    /**
     * Should <i>brp-repack-jars</i> be used in the RPM build. Defaults to <code>false</code>. If it is
     * <code>false</code> <i>brp-repack-jars</i> will be disabled by:<br/>
     * <code>%define __jar_repack 0</code> This will have no effect on RHEL5 or earlier release.
     *
     * @since 2.1-alpha-4
     */
    @Parameter
    private boolean repackJars = false;

    /**
     * A list of <code>%define</code> arguments
     */
    @Parameter
    private List<String> defineStatements;

    /**
     * Free-form lines that are written verbatim to the preamble of the spec file, after the tags the plugin
     * generates and before <code>%description</code>. Use them for tags and macros that have no parameter of their
     * own, such as <code>%{?systemd_requires}</code>. The plugin does not check the lines. The default is no lines.
     *
     * @since 2.5.0
     */
    @Parameter
    private List<String> preambleLines;

    /**
     * The default file mode (octal string) to assign to files when installed. <br/>
     * Only applicable to a <a href="map-params.html">Mapping</a> if <a href="map-params.html#filemode">filemode</a>, <a
     * href="map-params.html#username">username</a>, AND <a href="map-params.html#groupname">groupname</a> are
     * <b>NOT</b> populated.
     *
     * @since 2.0-beta-2
     */
    @Parameter
    private String defaultFilemode;

    /**
     * The default directory mode (octal string) to assign to directories when installed.<br/>
     * Only applicable to a <a href="map-params.html">Mapping</a> if <a href="map-params.html#filemode">filemode</a>, <a
     * href="map-params.html#username">username</a>, AND <a href="map-params.html#groupname">groupname</a> are
     * <b>NOT</b> populated.
     *
     * @since 2.0-beta-2
     */
    @Parameter
    private String defaultDirmode;

    /**
     * The default user name for files when installed.<br/>
     * Only applicable to a <a href="map-params.html">Mapping</a> if <a href="map-params.html#filemode">filemode</a>, <a
     * href="map-params.html#username">username</a>, AND <a href="map-params.html#groupname">groupname</a> are
     * <b>NOT</b> populated.
     *
     * @since 2.0-beta-2
     */
    @Parameter
    private String defaultUsername;

    /**
     * The default group name for files when installed.<br/>
     * Only applicable to a <a href="map-params.html">Mapping</a> if <a href="map-params.html#filemode">filemode</a>, <a
     * href="map-params.html#username">username</a>, AND <a href="map-params.html#groupname">groupname</a> are
     * <b>NOT</b> populated.
     *
     * @since 2.0-beta-2
     */
    @Parameter
    private String defaultGroupname;

    /**
     * Indicates if the execution should be disabled. If <code>true</code>, nothing will occur during execution. In a
     * project with packaging <code>rpm</code>, the project is then handled as a POM project, so that install and
     * deploy publish only its POM.
     *
     * @since 2.0
     */
    @Parameter(property = "rpm.disabled", defaultValue = "false")
    private boolean disabled;

    /**
     * The project property to read the calculated version from, normally set by the version mojo.
     *
     * @since 2.1-alpha-2
     */
    @Parameter(required = true, defaultValue = "rpm.version")
    private String versionProperty;

    /**
     * The project property to read the calculated release from, normally set by the version mojo.
     *
     * @since 2.1-alpha-2
     */
    @Parameter(required = true, defaultValue = "rpm.release")
    private String releaseProperty;

    /**
     * Indicates if a <code>Requires</code> entry is generated for each direct dependency of the project that has the
     * type <code>rpm</code>. The entry has the form <code>name &gt;= version-release</code>, with the three values read
     * from the dependency's rpm file, and is added to the entries of <a href="#requires">requires</a>. Transitive
     * dependencies are not considered.
     *
     * @since 2.5.0
     */
    @Parameter(property = "rpm.addDependencyBasedRequires", defaultValue = "false")
    private boolean addDependencyBasedRequires;

    /**
     * The changelog file. If the file does not exist, it is ignored.
     *
     * @since 2.0-beta-3
     */
    @Parameter
    private File changelogFile;

    /**
     * Option to copy the created RPM to another location
     * @since 2.1.
     */
    @Parameter(property = "rpm.copyTo")
    private File copyTo;

    //////////////////////////////////////////////////////////////////////////

    /**
     * @since 2.0
     */
    private final MavenFileFilter mavenFileFilter;

    private final SettingsDecrypter settingsDecrypter;

    /**
     * Current user system settings for use in Maven.
     *
     * @since 2.1.2
     */
    @Parameter(defaultValue = "${settings}", readonly = true)
    private Settings settings;

    /**
     * Indicates if the execution should be disabled for POM projects. If <code>true</code>, nothing will happen during
     * execution in projects with packaging "pom".
     * @since 2.1.6
     */
    @Parameter(defaultValue = "false")
    private boolean skipPOMs;

    /**
     * Indicates if the dependencies should be hard linked instead of copied.
     * <br />
     * <b>NOTE:</b> Hard link requires maven repository to be on same partition as project's build dir.
     *
     * @since 2.2.0
     */
    @Parameter(defaultValue = "false")
    private boolean hardLinkDependencies;

    /**
     * Indicates if the generated spec file should be attached to the project as a secondary artifact with type
     * <code>spec</code> and classifier <code>rpm-spec</code>, so that install and deploy publish it next to the rpm.
     * <br />
     * <b>NOTE:</b> Maven allows one attached artifact per type and classifier, so enable this in a single execution of
     * a project.
     *
     * @since 2.5.0
     */
    @Parameter(defaultValue = "false", property = "rpm.attachSpec")
    private boolean attachSpec;

    @Inject
    private MavenProjectHelper mavenProjectHelper;

    //////////////////////////////////////////////////////////////////////////

    /**
     * Maintains a mapping of macro keys to their values (either {@link RPMHelper#evaluateMacro(String) evaluated} or
     * set via {@link #defineStatements}.
     *
     * @since 2.1-alpha-1
     */
    private final Map<String, String> macroKeyToValue = new HashMap<>();

    /**
     * The key of the map is the directory where the files should be linked to. The value is the {@code List} of
     * {@link SoftlinkSource}s to be linked to.
     *
     * @since 2.0-beta-3
     */
    private final Map<String, List<SoftlinkSource>> linkTargetToSources = new LinkedHashMap<>();

    /** The root of the build area prior to calling rpmbuild. */
    private File buildroot;

    /** The root of the build area as used by rpmbuild. */
    private File rpmBuildroot;

    /** The changelog string. */
    private String changelog;

    /**
     * This is not set until {@link #execute() is called}.
     *
     * @since 2.1-alpha-1
     */
    private RPMHelper helper;

    /**
     * The {@link FilterWrapper filter wrappers} to use for file filtering.
     *
     * @since 2.0
     * @see #mavenFileFilter
     */
    private List<FilterWrapper> defaultFilterWrappers;

    // // // Mojo methods/////////////////////////////////////////////////////

    /** {@inheritDoc} */
    @Override
    public final void execute() throws MojoExecutionException, MojoFailureException {
        if (skipPOMs && isPOM()) {
            getLog().info("skipping because artifact is a pom (skipPOMs)");
            return;
        }

        if (disabled) {
            getLog().info("MOJO is disabled. Doing nothing.");

            // Nothing is packaged, so install and deploy handle the project as a POM project.
            // maven-install-plugin and maven-deploy-plugin 3.x check the project artifact, not the packaging.
            if ("rpm".equals(this.project.getPackaging())) {
                this.project.setPackaging("pom");
                this.project.setArtifact(new ProjectArtifact(this.project));
            }

            return;
        }

        addPrefixToPrefixes();

        helper = new RPMHelper(this);

        checkParams(helper);

        final String classifier = getClassifier();

        if (classifier != null) {
            workarea = new File(workarea, name + '-' + classifier);
        } else {
            workarea = new File(workarea, name);
        }

        buildWorkArea();

        // set up the maven file filter and FilteringDirectoryArchiver
        setDefaultWrappers();
        final FilteringDirectoryArchiver copier = new FilteringDirectoryArchiver();
        copier.setMavenFileFilter(mavenFileFilter);
        new FileHelper(this, copier).installFiles();

        writeSpecFile();

        this.loadGpgPassphrase();

        helper.buildPackage();

        afterExecution();

        attachSpecFile();

        if (this.copyTo != null) {
            makeSecondCopy();
        }
    }

    /**
     * @return The Maven project used by this MOJO
     */
    MavenProject getProject() {
        if (project.getExecutionProject() != null) {
            return project.getExecutionProject();
        }

        return project;
    }

    /**
     * @return Whether the artifact is a POM or not
     */
    private boolean isPOM() {
        return "pom".equalsIgnoreCase(getProject().getArtifact().getType());
    }

    /**
     * Adds {@link #prefix} to {@link #prefixes}, so that the spec file has a <code>Prefix</code> line for both.
     */
    void addPrefixToPrefixes() {
        if (this.prefix != null) {
            if (this.prefixes == null) {
                this.prefixes = new ArrayList<>();
            }
            this.prefixes.add(prefix);
        }
    }

    private void makeSecondCopy() throws MojoFailureException {
        try {
            this.getLog().info("Copy " + this.getRPMFile() + " to " + copyTo);
            FileHelper.copyFile(this.getRPMFile(), copyTo);
        } catch (IOException e) {
            throw new MojoFailureException("Unable to copy file", e);
        }
    }

    /**
     * Will be called on completion of {@link #execute()}. Provides subclasses an opportunity to perform any post
     * execution logic (such as attaching an artifact).
     *
     * @throws MojoExecutionException If an error occurs.
     * @throws MojoFailureException If failure occurs.
     */
    protected void afterExecution() throws MojoExecutionException, MojoFailureException {}

    /**
     * Provides an opportunity for subclasses to provide an additional classifier for the rpm workarea.<br>
     * By default this implementation returns {@code null}, which indicates that no additional classifier should be
     * used.
     *
     * @return An additional classifier to use for the rpm workarea or {@code null} if no additional classifier should
     *         be used.
     */
    String getClassifier() {
        return null;
    }

    /**
     * Returns the generated rpm {@link File}.
     *
     * @return The generated rpm {@link File}.
     */
    protected File getRPMFile() {
        File rpms = new File(workarea, "RPMS");
        File archDir = new File(rpms, targetArch);

        return new File(archDir, name + '-' + projversion + '-' + release + '.' + targetArch + ".rpm");
    }

    /**
     * @throws MojoExecutionException
     */
    private void setDefaultWrappers() throws MojoExecutionException {
        final MavenResourcesExecution mavenResourcesExecution = new MavenResourcesExecution();
        mavenResourcesExecution.setEscapeString(escapeString);

        try {
            defaultFilterWrappers = mavenFileFilter.getDefaultFilterWrappers(
                    project, filters, false, this.session, mavenResourcesExecution);
        } catch (MavenFilteringException e) {
            getLog().error("fail to build filering wrappers " + e.getMessage());
            throw new MojoExecutionException(e.getMessage(), e);
        }
    }

    /**
     * Build the structure of the work area.
     *
     * @throws MojoFailureException if a directory cannot be built
     * @throws MojoExecutionException if buildroot cannot be cleared (if exists)
     */
    private void buildWorkArea() throws MojoFailureException, MojoExecutionException {
        final String[] topdirs = {"BUILD", "RPMS", "SOURCES", "SPECS", "SRPMS", "tmp-buildroot", "buildroot"};

        // Build the top directory
        if (!workarea.exists()) {
            getLog().info("Creating directory " + workarea.getAbsolutePath());
            if (!workarea.mkdirs()) {
                throw new MojoFailureException("Unable to create directory " + workarea.getAbsolutePath());
            }
        }

        validateWorkarea();

        // Build each directory in the top directory
        for (String topdir : topdirs) {
            File dir = new File(workarea, topdir);
            if (dir.exists()) {
                getLog().info("Directory " + dir.getAbsolutePath() + " already exists. Deleting all contents.");

                try {
                    FileHelper.cleanDirectory(dir);
                } catch (IOException e) {
                    throw new MojoExecutionException("Unable to clear directory: " + dir.getName(), e);
                }
            } else {
                getLog().info("Creating directory " + dir.getAbsolutePath());
                if (!dir.mkdir()) {
                    throw new MojoFailureException("Unable to create directory " + dir.getAbsolutePath());
                }
            }
        }

        // set build root variable
        buildroot = new File(workarea, "tmp-buildroot");
        rpmBuildroot = new File(workarea, "buildroot");
    }

    /**
     * Check the parameters for validity.
     *
     * @throws MojoFailureException if an invalid parameter is found
     * @throws MojoExecutionException if an error occurs reading a script
     */
    private void checkParams(RPMHelper helper) throws MojoExecutionException, MojoFailureException {
        Log log = getLog();

        // Retrieve any versions set by the VersionMojo
        if (versionProperty != null) {
            String projversion = this.project.getProperties().getProperty(versionProperty);
            if (projversion != null) {
                this.projversion = projversion;
            }
        }
        if (releaseProperty != null) {
            String release = this.project.getProperties().getProperty(releaseProperty);
            if (release != null) {
                this.release = release;
            }
        }

        // calculate versions if neccessary, check for existing maven modifier and split them accordingly
        if (this.projversion == null
                || this.release == null
                || this.projversion.contains("-")) { // including -SNAPSHOT and 1-34
            final VersionHelper.Version version = new VersionHelper(this).calculateVersion();
            this.projversion = version.version;
            this.release = version.release;
        }

        log.debug("project version = " + this.projversion);
        log.debug("project release = " + this.release);

        // evaluate needarch and populate targetArch
        if (needarch == null || needarch.length() == 0 || "false".equalsIgnoreCase(needarch)) {
            targetArch = "noarch";
        } else if ("true".equalsIgnoreCase(needarch)) {
            targetArch = helper.getArch();
        } else {
            targetArch = needarch;
        }
        log.debug("targetArch = " + targetArch);

        // provide default targetOS if value not given
        if (targetOS == null || targetOS.length() == 0) {
            targetOS = System.getProperty("os.name").toLowerCase(Locale.US);
        }
        log.debug("targetOS = " + targetOS);

        if (targetVendor == null || targetVendor.length() == 0) {
            targetVendor = helper.getHostVendor();
        }
        log.debug("targetVendor = " + targetVendor);

        // Various checks in the mappings
        for (Mapping map : mappings) {
            if (map.getDirectory() == null) {
                throw new MojoFailureException("<mapping> element must contain the destination directory");
            }
            if (map.isGhost()
                    && ((map.getSources() != null && !map.getSources().isEmpty())
                            || map.getArtifact() != null
                            || map.getDependency() != null)) {
                throw new MojoFailureException(
                        "<mapping> with <ghost> must not contain sources, an artifact or a dependency: "
                                + map.getDirectory());
            }
            if (map.getSources() != null) {
                for (Source src : map.getSources()) {
                    if (src.getLocation() == null) {
                        throw new MojoFailureException("<mapping><source> tag must contain the source directory");
                    }
                }
            }
        }

        if ((changelog == null) && (changelogFile != null)) {
            if (!changelogFile.exists()) {
                log.debug(changelogFile.getAbsolutePath() + " does not exist - ignoring");
            } else {
                try {
                    StringBuilder sb = new StringBuilder();
                    BufferedReader br = new BufferedReader(new FileReader(changelogFile));
                    while (br.ready()) {
                        String line = br.readLine();
                        sb.append(line);
                        sb.append('\n');
                    }
                    br.close();
                    changelog = sb.toString();
                } catch (Throwable t) {
                    throw new MojoExecutionException("Unable to read " + changelogFile.getAbsolutePath(), t);
                }
            }
        }

        // generate license text if not set
        if (license == null) {
            license = generateDefaultCopyrightText();
        }

        // if this package obsoletes any packages, make sure those packages are added to the provides list
        if (obsoletes != null && "true".equals(System.getProperty("disable.mrpm24"))) {
            // this block is incorrectly implemented, however we want to provide capability
            // to enable this if needed in the next few releases, after that remove it completely
            if (provides == null) {
                provides = obsoletes;
            } else {
                provides.addAll(obsoletes);
            }
        }

        if (!repackJars) {
            if (defineStatements == null) {
                defineStatements = new ArrayList<>();
            }

            defineStatements.add("__jar_repack 0");
        }

        processDefineStatements();

        if (addDependencyBasedRequires) {
            appendDependencyBasedRequires();
        }
    }

    /**
     * Extends {@link #requires} with a require for each direct rpm-type dependency of the project, requiring the same
     * or a higher version as the resolved dependency.
     *
     * @throws MojoExecutionException if the rpm file of a dependency cannot be read.
     * @since 2.5.0
     */
    private void appendDependencyBasedRequires() throws MojoExecutionException {
        if (this.requires == null) {
            this.requires = new LinkedHashSet<>();
        }
        for (Artifact dependencyArtifact : selectRpmDependencies(project.getArtifacts(), project.getDependencies())) {
            getLog().debug("Determining rpm name and version of rpm-dependency " + dependencyArtifact);
            File rpmFile = dependencyArtifact.getFile();
            if (rpmFile == null) {
                throw new MojoExecutionException("The rpm dependency " + dependencyArtifact
                        + " has no file, so its name and version cannot be read; addDependencyBasedRequires needs it"
                        + " resolved (in a reactor build, run at least the package phase)");
            }
            String rpmName = helper.getRpmAttribute(rpmFile, "NAME");
            String rpmVersion = helper.getRpmAttribute(rpmFile, "VERSION");
            String rpmRelease = helper.getRpmAttribute(rpmFile, "RELEASE");
            String require = dependencyRequire(rpmName, rpmVersion, rpmRelease);
            getLog().info("Add dependency-based require: " + require);
            requires.add(require);
        }
    }

    /**
     * Selects the resolved artifacts that belong to a direct dependency of type <code>rpm</code>.
     * {@link MavenProject#getArtifacts()} holds all resolved artifacts, transitive ones included, and
     * {@link MavenProject#getDependencyArtifacts()} is deprecated, so the direct dependencies are matched by their
     * conflict ID (<code>groupId:artifactId:type[:classifier]</code>).
     *
     * @param resolved The resolved artifacts of the project.
     * @param dependencies The dependencies declared by the project.
     * @return The resolved artifacts of the direct rpm dependencies, in the order of <code>resolved</code>.
     */
    static List<Artifact> selectRpmDependencies(Collection<Artifact> resolved, List<Dependency> dependencies) {
        Set<String> direct = new HashSet<>();
        for (Dependency dependency : dependencies) {
            if (RPM_TYPE.equals(dependency.getType())) {
                direct.add(dependency.getManagementKey());
            }
        }
        List<Artifact> selected = new ArrayList<>();
        for (Artifact artifact : resolved) {
            if (RPM_TYPE.equals(artifact.getType()) && direct.contains(artifact.getDependencyConflictId())) {
                selected.add(artifact);
            }
        }
        return selected;
    }

    /**
     * Builds the require entry for a dependency.
     *
     * @return <code>name &gt;= version-release</code>
     */
    static String dependencyRequire(String name, String version, String release) {
        return name + " >= " + version + "-" + release;
    }

    /**
     * Put all name/value pairs in {@link #defineStatements} in {@link #macroKeyToValue}.
     *
     * @since 2.1-alpha-1
     */
    private void processDefineStatements() {
        if (defineStatements == null) {
            return;
        }
        for (String define : defineStatements) {
            String[] parts = define.split(" ");
            if (parts.length == 2) {
                macroKeyToValue.put(parts[0], parts[1]);
            }
        }
    }

    /**
     * Validate that {@link #workarea} is a {@link File#isDirectory() directory} and that the
     * {@link File#getAbsolutePath()} does not contain any spaces.
     *
     * @throws MojoExecutionException
     */
    private void validateWorkarea() throws MojoExecutionException {
        if (!workarea.isDirectory()) {
            throw new MojoExecutionException(workarea + " is not a directory");
        }

        if (workarea.getAbsolutePath().trim().indexOf(" ") != -1) {
            throw new MojoExecutionException(workarea + " contains a space in path");
        }
    }

    /**
     * The deepest chain of macros that refer to each other that {@link #evaluateMacro(String)} follows.
     */
    /** The artifact type of rpm dependencies. */
    private static final String RPM_TYPE = "rpm";

    private static final int MAX_MACRO_DEPTH = 16;

    /**
     * Matches a reference to a macro in the value of a {@link #defineStatements define statement}, as
     * <code>%{name}</code> or <code>%name</code>, but not the escaped <code>%%</code>.
     */
    private static final Pattern MACRO_REFERENCE =
            Pattern.compile("(?<!%)%(?:\\{([^}%]+)\\}|([A-Za-z_][A-Za-z0-9_]*))");

    /**
     * Determines the actual value for the <i>macro</i>. Will check both {@link #defineStatements} and
     * {@link RPMHelper#evaluateMacro(String)}. Macros that the value of a define statement refers to are expanded
     * too, to a depth of {@value #MAX_MACRO_DEPTH}.
     *
     * @param macro The macro to evaluate.
     * @return The literal value or name of macro if it has no value.
     * @throws MojoExecutionException if the macros refer to each other in a loop or too deeply
     * @since 2.1-alpha-1
     */
    String evaluateMacro(String macro) throws MojoExecutionException {
        return evaluateMacro(macro, new ArrayList<>());
    }

    private String evaluateMacro(String macro, List<String> chain) throws MojoExecutionException {
        if (chain.contains(macro)) {
            chain.add(macro);
            throw new MojoExecutionException("Macro " + macro + " refers to itself: " + String.join(" -> ", chain));
        }
        if (chain.size() >= MAX_MACRO_DEPTH) {
            throw new MojoExecutionException("Macro " + chain.get(0) + " is nested more than " + MAX_MACRO_DEPTH
                    + " levels deep: " + String.join(" -> ", chain));
        }

        if (macroKeyToValue.containsKey(macro)) {
            final String raw = macroKeyToValue.get(macro);
            if (raw.indexOf('%') < 0) {
                return raw;
            }
            chain.add(macro);
            final Matcher matcher = MACRO_REFERENCE.matcher(raw);
            final StringBuffer expanded = new StringBuffer(raw.length());
            while (matcher.find()) {
                final String name = matcher.group(1) != null ? matcher.group(1) : matcher.group(2);
                matcher.appendReplacement(expanded, Matcher.quoteReplacement(evaluateMacro(name, chain)));
            }
            matcher.appendTail(expanded);
            chain.remove(chain.size() - 1);
            return expanded.toString();
        }

        final String value = helper.evaluateMacro(macro);
        macroKeyToValue.put(macro, value);

        return value;
    }

    /**
     * Write the SPEC file.
     *
     * @throws MojoExecutionException if an error occurs writing the file
     */
    private void writeSpecFile() throws MojoExecutionException {
        File specf = getSpecFile();

        try {
            getLog().info("Creating spec file " + specf.getAbsolutePath());
            PrintWriter spec = new UnixPrintWriter(new FileWriter(specf));
            try {
                new SpecWriter(this, spec).writeSpecFile();
            } finally {
                spec.close();
            }
        } catch (IOException e) {
            throw new MojoExecutionException("Unable to write " + specf.getAbsolutePath(), e);
        }
    }

    /**
     * @return The spec file that {@link #writeSpecFile()} writes.
     */
    private File getSpecFile() {
        return new File(new File(workarea, "SPECS"), name + ".spec");
    }

    /**
     * Attaches the spec file to the project if {@link #attachSpec} is set.
     */
    void attachSpecFile() {
        if (!attachSpec) {
            return;
        }

        final File specFile = getSpecFile();
        getLog().debug("Adding spec file as attached artifact with 'rpm-spec' classifier: "
                + specFile.getAbsolutePath());
        mavenProjectHelper.attachArtifact(project, "spec", "rpm-spec", specFile);
    }

    /**
     * Generates a default copyright text from {@link MavenProject#getOrganization()} and
     * {@link MavenProject#getInceptionYear()}.
     *
     * @return Generated copyright text from the organization name and inception year.
     */
    private String generateDefaultCopyrightText() {
        String copyrightText;
        String year = project.getInceptionYear();
        String organization = project.getOrganization() == null
                ? null
                : project.getOrganization().getName();
        if ((year != null) && (organization != null)) {
            copyrightText = year + " " + organization;
        } else {
            copyrightText = year == null ? organization : year;
        }
        return "(c) " + copyrightText;
    }

    /**
     * @return Returns the {@link #linkTargetToSources}.
     */
    final Map<String, List<SoftlinkSource>> getLinkTargetToSources() {
        return this.linkTargetToSources;
    }

    /**
     * @return Returns the {@link #name}.
     */
    final String getName() {
        return this.name;
    }

    /**
     * @return Returns the {@link #release}.
     */
    @Override
    public final String getRelease() {
        return this.release;
    }

    /**
     * @return Returns the configured numericModifierAsRelease attribute.
     */
    @Override
    public final boolean isNumericModifierAsRelease() {
        return this.numericModifierAsRelease;
    }

    @Override
    public Date getBuildTimestamp() {
        return session == null ? new Date() : session.getStartTime();
    }

    /**
     * @return Returns the {@link #description}.
     */
    final String getDescription() {
        return this.description;
    }

    /**
     * @return Returns the {@link #summary}.
     */
    final String getSummary() {
        return this.summary;
    }

    /**
     * @return Returns the {@link #license}.
     */
    final String getLicense() {
        return this.license;
    }

    /**
     * @return Returns the {@link #epoch}.
     */
    final String getEpoch() {
        return this.epoch;
    }

    /**
     * @return Returns the {@link #distribution}.
     */
    final String getDistribution() {
        return this.distribution;
    }

    /**
     * @return Returns the {@link #icon}.
     */
    final File getIcon() {
        return this.icon;
    }

    /**
     * @return Returns the {@link #vendor}.
     */
    final String getVendor() {
        return this.vendor;
    }

    /**
     * @return Returns the {@link #url}.
     */
    final String getUrl() {
        return this.url;
    }

    /**
     * @return Returns the {@link #group}.
     */
    final String getGroup() {
        return this.group;
    }

    /**
     * @return Returns the {@link #packager}.
     */
    final String getPackager() {
        return this.packager;
    }

    /**
     * @return Returns the {@link #autoProvides}.
     */
    final boolean isAutoProvides() {
        return this.autoProvides;
    }

    /**
     * @return Returns the {@link #autoRequires}.
     */
    final boolean isAutoRequires() {
        return this.autoRequires;
    }

    /**
     * @return Returns the {@link #provides}.
     */
    final LinkedHashSet<String> getProvides() {
        return this.provides;
    }

    /**
     * @return Returns the {@link #requires}.
     */
    final LinkedHashSet<String> getRequires() {
        return this.requires;
    }

    /**
     * @return Returns the {@link #buildRequires}.
     */
    final LinkedHashSet<String> getBuildRequires() {
        return this.buildRequires;
    }

    /**
     * @return Returns the {@link #requiresPre}.
     */
    final LinkedHashSet<String> getRequiresPre() {
        return this.requiresPre;
    }

    /**
     * @return Returns the {@link #requiresPreun}.
     */
    final LinkedHashSet<String> getRequiresPreun() {
        return this.requiresPreun;
    }

    /**
     * @return Returns the {@link #requiresPost}.
     */
    final LinkedHashSet<String> getRequiresPost() {
        return this.requiresPost;
    }

    /**
     * @return Returns the {@link #prereqs}.
     */
    final LinkedHashSet<String> getPrereqs() {
        return this.prereqs;
    }

    /**
     * @return Returns the {@link #obsoletes}.
     */
    final LinkedHashSet<String> getObsoletes() {
        return this.obsoletes;
    }

    /**
     * @return Returns the {@link #conflicts}.
     */
    final LinkedHashSet<String> getConflicts() {
        return this.conflicts;
    }

    /**
     * @return Returns the {@link #recommends}.
     */
    final LinkedHashSet<String> getRecommends() {
        return this.recommends;
    }

    /**
     * @return Returns the {@link #suggests}.
     */
    final LinkedHashSet<String> getSuggests() {
        return this.suggests;
    }

    /**
     * @return Returns the {@link #supplements}.
     */
    final LinkedHashSet<String> getSupplements() {
        return this.supplements;
    }

    /**
     * @return Returns the {@link #enhances}.
     */
    final LinkedHashSet<String> getEnhances() {
        return this.enhances;
    }

    final List<String> getPrefixes() {
        return prefixes;
    }

    /**
     * @return Returns the {@link #mappings}.
     */
    final List<Mapping> getMappings() {
        return this.mappings;
    }

    /**
     * @return Returns the {@link #prepareScriptlet}.
     */
    final Scriptlet getPrepareScriptlet() {
        return this.prepareScriptlet;
    }

    /**
     * @return Returns the {@link #preinstallScriptlet}.
     */
    final Scriptlet getPreinstallScriptlet() {
        return this.preinstallScriptlet;
    }

    /**
     * @return Returns the {@link #postinstallScriptlet}.
     */
    final Scriptlet getPostinstallScriptlet() {
        return this.postinstallScriptlet;
    }

    /**
     * @return Returns the {@link #installScriptlet}.
     */
    final Scriptlet getInstallScriptlet() {
        return this.installScriptlet;
    }

    /**
     * @return Returns the {@link #preremoveScriptlet}.
     */
    final Scriptlet getPreremoveScriptlet() {
        return this.preremoveScriptlet;
    }

    /**
     * @return Returns the {@link #postremoveScriptlet}.
     */
    final Scriptlet getPostremoveScriptlet() {
        return this.postremoveScriptlet;
    }

    /**
     * @return Returns the {@link #verifyScriptlet}.
     */
    final Scriptlet getVerifyScriptlet() {
        return this.verifyScriptlet;
    }

    /**
     * @return Returns the {@link #cleanScriptlet}.
     */
    final Scriptlet getCleanScriptlet() {
        return this.cleanScriptlet;
    }

    /**
     * @return Returns the {@link #pretransScriptlet}.
     */
    final Scriptlet getPretransScriptlet() {
        return this.pretransScriptlet;
    }

    /**
     * @return Returns the {@link #posttransScriptlet}.
     */
    final Scriptlet getPosttransScriptlet() {
        return this.posttransScriptlet;
    }

    /**
     * @return Returns the {@link #triggers}.
     */
    final List<BaseTrigger> getTriggers() {
        return this.triggers;
    }

    /**
     * @return Returns the {@link #defineStatements}.
     */
    final List<String> getDefineStatements() {
        return this.defineStatements;
    }

    /**
     * @return Returns the {@link #preambleLines}.
     */
    final List<String> getPreambleLines() {
        return this.preambleLines;
    }

    /**
     * @return Returns the {@link #defaultFilemode}.
     */
    final String getDefaultFilemode() {
        return this.defaultFilemode;
    }

    /**
     * @return Returns the {@link #defaultDirmode}.
     */
    final String getDefaultDirmode() {
        return this.defaultDirmode;
    }

    /**
     * @return Returns the {@link #defaultUsername}.
     */
    final String getDefaultUsername() {
        return this.defaultUsername;
    }

    /**
     * @return Returns the {@link #defaultGroupname}.
     */
    final String getDefaultGroupname() {
        return this.defaultGroupname;
    }

    /**
     * @return Returns the {@link #buildroot}.
     */
    final File getBuildroot() {
        return this.buildroot;
    }

    /**
     * @return Returns the {@link #rpmBuildroot}.
     */
    final File getRPMBuildroot() {
        return this.rpmBuildroot;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public final String getVersion() {
        return this.projversion;
    }

    /**
     * @return Returns the {@link #changelog}.
     */
    final String getChangelog() {
        return this.changelog;
    }

    /**
     * @return Returns the {@link #targetArch}.
     */
    final String getTargetArch() {
        return this.targetArch;
    }

    /**
     * @return Returns the {@link #targetOS}.
     */
    final String getTargetOS() {
        return this.targetOS;
    }

    /**
     * @return Returns the {@link #targetVendor}.
     */
    final String getTargetVendor() {
        return this.targetVendor;
    }

    /**
     * @return Returns the {@link #keypath}.
     */
    final File getKeypath() {
        return this.keypath;
    }
    /**
     * @return Returns the {@link #keyname}.
     */
    final String getKeyname() {
        return this.keyname;
    }

    /**
     * @return Returns the {@link #keyPassphrase}.
     */
    final Passphrase getKeyPassphrase() {
        return this.keyPassphrase;
    }

    /**
     * @return Returns the {@link #signHashAlgorithm}.
     */
    final String getSignHashAlgorithm() {
        return this.signHashAlgorithm;
    }

    /**
     * @return Returns the {@link #keyExpectTimeout}.
     */
    final int getKeyExpectTimeout() {
        return this.keyExpectTimeout;
    }

    /**
     * @return Returns the {@link #workarea}.
     */
    final File getWorkarea() {
        return this.workarea;
    }

    /**
     * @return Returns the {@link #artifact}.
     */
    final Artifact getArtifact() {
        return this.artifact;
    }

    /**
     * @return Returns the {@link #attachedArtifacts}.
     */
    final List<Artifact> getAttachedArtifacts() {
        return this.attachedArtifacts;
    }

    /**
     * Returns the {@link FilterWrapper wrappers} to use for filtering resources.
     *
     * @return Returns the {@code FilterWrapper}s to use for filtering resources.
     */
    final List<FilterWrapper> getFilterWrappers() {
        return this.defaultFilterWrappers;
    }

    /**
     * @return Returns the {@link #hardLinkDependencies}
     */
    final boolean isHardLinkDependencies() {
        return hardLinkDependencies;
    }

    /**
     * @return the rpmbuildStage
     */
    final String getRpmbuildStage() {
        return rpmbuildStage;
    }

    /**
     * @return the {@link #rpmbuildArgs}
     */
    final List<String> getRpmbuildArgs() {
        return rpmbuildArgs;
    }

    /**
     * @param rpmbuildStage the rpmRpmbuildStage to set
     */
    final void setRpmbuildStage(String rpmbuildStage) {
        this.rpmbuildStage = rpmbuildStage;
    }

    /**
     * Load and decrypt gpg passphrase from maven settings if not given from plugin configuration
     *
     * @throws MojoFailureException
     */
    void loadGpgPassphrase() throws MojoFailureException {
        if (this.keyPassphrase == null && passphraseServerId != null) {
            Server server = this.settings.getServer(passphraseServerId);

            if (server != null) {
                if (server.getPassphrase() != null) {
                    SettingsDecryptionResult result =
                            settingsDecrypter.decrypt(new DefaultSettingsDecryptionRequest(server));
                    if (!result.getProblems().isEmpty()) {
                        SettingsProblem problem = result.getProblems().get(0);
                        throw new MojoFailureException(
                                "Unable to decrypt gpg password: " + problem.getMessage(), problem.getException());
                    }
                    this.keyPassphrase = new Passphrase();
                    this.keyPassphrase.setPassphrase(result.getServer().getPassphrase());
                }
            }
        }
    }
}
