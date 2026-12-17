"""Die Teilen-Aktivität mit zwei gekoppelten lokalen Display-Empfängern testen."""
import os
from pathlib import Path
import sys
from two_clients import Client


def choose(client,name):
    client.tap(client.wait(lambda n:n.get('content-desc')=='Zielgerät für die Anzeige'))
    client.tap(client.text(name))
    client.text(name)


def main():
    build=os.environ['BUILD_DIR']
    serial,pin=sys.argv[1:]
    client=Client(serial,private=True)
    package='de.heimnetz.remote.test'
    second_bound=False
    def setup(name,port):
        return dict(api_version='v1',server_name=name,url=f'https://localhost:{port}',
                    certificate_sha256=pin,pairing_secret='fixture-'+name,expires_in=300)
    try:
        client.open(build,setup('A',18473),reverse=True)
        client.cmd('reverse','--no-rebind','tcp:18474','tcp:18474')
        second_bound=True
        client.open(build,setup('B',18474),label='azi',clear=False)
        if 'package:' in client.cmd('shell','pm','list','packages',package):
            client.cmd('uninstall',package)
        client.cmd('install','--no-incremental',str(Path(build)/'test-debug.apk'))
        for mode,mime,preview,selected in [
            ('link','text/plain','https://example.org/heimnetz-display','azi'),
            ('image','image/png','image.png','Arnold'),
            ('pdf','application/pdf','test.pdf','Arnold')]:
            found=client.cmd('shell','cmd','package','query-activities','--brief','-a','android.intent.action.SEND','-t',mime)
            assert 'de.heimnetz.remote/.DisplayShare' in found
            client.cmd('shell','am','start','-W','-n',package+'/de.heimnetz.remote.ShareFixtureSender','--es','mode',mode)
            client.text(preview)
            client.wait(lambda n:n.get('text')=='Öffnen' and n.get('enabled')=='true')
            if mode=='image':
                client.text('azi')  # Nach dem Link ist Display B vorausgewählt.
                choose(client,selected)
            elif mode=='link':
                choose(client,selected)
            client.text(selected)
            client.tap(client.text('Öffnen'))
            client.wait(lambda n:n.get('text')=='Am Bildschirm geöffnet.',seconds=35)
            print(f'{mode}: Vorschau, Ziel {selected} und bestätigte Übergabe',flush=True)
            client.tap(client.text('Schließen'))
    finally:
        if second_bound:client.cmd('reverse','--remove','tcp:18474')
        client.close()
        if 'package:' in client.cmd('shell','pm','list','packages',package):
            client.cmd('uninstall',package)


if __name__=='__main__':
    main()
