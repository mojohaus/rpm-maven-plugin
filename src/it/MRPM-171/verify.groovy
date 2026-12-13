// noDefaultExcludes keeps the .svn directories; rpmbuild moves tmp-buildroot into buildroot
def root = ['buildroot', 'tmp-buildroot'].collect { new File(basedir, "target/rpm/MRPM-171/$it/tmp/MRPM-171") }.find { it.isDirectory() }
assert root != null
assert new File(root, '.svn/pom.xml').isFile()
assert new File(root, 'sub/.svn/pom.xml').isFile()
