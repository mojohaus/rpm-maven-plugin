def spec = new File(basedir, 'target/rpm/MRPM-169/SPECS/MRPM-169.spec').text
assert spec.contains('ln -s /etc/hosts $RPM_BUILD_ROOT/usr/myapp/hosts')
assert spec.contains('ln -s /etc $RPM_BUILD_ROOT/usr/myapp/etc')
assert spec.contains('%defattr(755,myuser,mygroup,-)')
assert new File(basedir, 'target/MRPM-169-1.0-SNAPSHOT.rpm').isFile() : 'copyTo did not copy the RPM'
