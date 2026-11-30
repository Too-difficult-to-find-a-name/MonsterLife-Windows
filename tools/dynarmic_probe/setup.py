"""Acquire pinned upstream probe dependencies into ignored runtime/, with SHA-256 checks."""
import hashlib
import json
from pathlib import Path
import urllib.request

ROOT = Path(__file__).resolve().parents[2]
COMMIT = '5d875ee0c6d4250664a2a01705cf94e76c4c3951'
BASE = f'https://raw.githubusercontent.com/zhkl0228/unidbg/{COMMIT}/'
JAVA = 'backend/dynarmic/src/main/java/com/github/unidbg/arm/backend/dynarmic/'
FILES = {
    'dynarmic.dll': (BASE+'backend/dynarmic/src/main/resources/natives/windows_64/dynarmic.dll',
                     '287b85a46596416be44fe749db00fe95a77aa5728099c8e416c0f21cf606c13a'),
    'Dynarmic.java': (BASE+JAVA+'Dynarmic.java', '54a5d109b8a4583d4db8e33c4732902661692a8998d3cc6cf72956bd595d4f6b'),
    'DynarmicCallback.java': (BASE+JAVA+'DynarmicCallback.java', 'a03fea09b9db30771facf01f19994a23506a1edd3dc9cb107e04e04048aaeabc'),
    'DynarmicException.java': (BASE+JAVA+'DynarmicException.java', 'e327b8f828919fe76f390174bbbb0cee934036a51cefd72604cc3fdeaef2088e'),
    'LICENSE': (BASE+'LICENSE', 'c71d239df91726fc519c6eb72d318ec65820627232b2f796219e87dcf35d0ab4'),
    'slf4j-api-2.0.17.jar': ('https://repo.maven.apache.org/maven2/org/slf4j/slf4j-api/2.0.17/slf4j-api-2.0.17.jar',
                            '7b751d952061954d5abfed7181c1f645d336091b679891591d63329c622eb832'),
}


def setup():
    destination = ROOT/'runtime/toolchains/dynarmic'
    destination.mkdir(parents=True, exist_ok=True)
    records = []
    for name, (url, expected) in FILES.items():
        target = destination/name
        data = target.read_bytes() if target.exists() else urllib.request.urlopen(url, timeout=60).read()
        actual = hashlib.sha256(data).hexdigest()
        if actual != expected:
            raise ValueError(f'{name}: SHA-256 mismatch; existing file left unchanged')
        if not target.exists():
            temporary = target.with_suffix(target.suffix+'.download')
            temporary.write_bytes(data)
            temporary.replace(target)
        records.append(dict(name=name, url=url, sha256=actual, bytes=len(data)))
    manifest = dict(repository='zhkl0228/unidbg', commit=COMMIT, files=records,
                    provenance='Upstream published DLL; not locally rebuilt. File hashes pin observed upstream files, not an independent source-to-binary reproducibility claim.')
    (destination/'upstream.json').write_text(json.dumps(manifest, indent=2), encoding='utf-8')
    print(json.dumps(dict(directory=str(destination), verified=len(records))))


if __name__ == '__main__':
    setup()
