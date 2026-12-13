def spec = new File(basedir, 'target/rpm/MRPM-173/SPECS/MRPM-173.spec').readLines()
assert spec.contains('ln -s /opt/testdir $RPM_BUILD_ROOT/opt/targetdir_symlink')
assert spec.contains('%attr(664,root,root)  "/opt/targetdir_symlink"')
assert spec.contains('%attr(664,root,root)  "/opt/testdir/additional_testdir/test4.txt"')
// directoryIncluded is false for /opt, so the spec must not own it
assert !spec.any { it.endsWith('"/opt"') }
