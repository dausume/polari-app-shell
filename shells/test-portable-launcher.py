import os, subprocess, tempfile, unittest
from pathlib import Path
SCRIPT=Path(__file__).with_name('polari-app-shell.sh')
class Launcher(unittest.TestCase):
    def invoke(self, status=0, jars=True, args=()):
        with tempfile.TemporaryDirectory() as tmp:
            root=Path(tmp);java=root/'lib/runtime/bin/java';java.parent.mkdir(parents=True)
            java.write_text('#!/bin/sh\nif [ "$1" = -version ]; then echo \'openjdk version "17.0.1"\' >&2; exit 0; fi\nprintf "%s\\n" "$@" > "$ARGS"\necho fixture-error >&2\nexit "$STATUS"\n');java.chmod(0o755)
            if jars:(root/'lib/app').mkdir();(root/'lib/app/desktop.jar').touch()
            result=subprocess.run(['bash',str(SCRIPT),*args],capture_output=True,text=True,env={**os.environ,'POLARI_SHELL_HOME':tmp,'XDG_STATE_HOME':str(root/'state'),'ARGS':str(root/'args'),'STATUS':str(status),'DISPLAY':''})
            return result,(root/'args').read_text() if (root/'args').exists() else '', (root/'state/polari-shell/startup.log').read_text() if (root/'state/polari-shell/startup.log').exists() else ''
    def test_config_argument_preserved(self):
        result,args,_=self.invoke(args=('--config','a path/config.json'))
        self.assertEqual(result.returncode,0);self.assertIn('a path/config.json',args)
        self.assertIn('org.polari.shell.desktop.DesktopMain',args)
    def test_failure_visible_and_status_preserved(self):
        result,_,log=self.invoke(status=23)
        self.assertEqual(result.returncode,23);self.assertIn('status 23',result.stderr);self.assertIn('fixture-error',log)
    def test_missing_application_fails(self):
        result,_,_=self.invoke(jars=False);self.assertNotEqual(result.returncode,0)
    def test_diagnostic_does_not_launch_gui(self):
        result,args,_=self.invoke(args=('--diagnose',));self.assertEqual(result.returncode,0);self.assertEqual(args,'')
if __name__=='__main__':unittest.main()
