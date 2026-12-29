from pathlib import Path
import zipfile,json
from collections import Counter
from lxml import etree
root=Path(__file__).resolve().parents[3]/'.tools'/'reader-fix-qa-20261204'/'reported-books'
parser=etree.XMLParser(resolve_entities=False,load_dtd=False,no_network=True)
for case in [4,7,8,12,16,17,18,19]:
    with zipfile.ZipFile(root/('case-%02d.epub'%case)) as z:
        names=[n for n in z.namelist() if n.lower()=='meta-inf/encryption.xml']
        shapes=Counter()
        for n in names:
            r=etree.fromstring(z.read(n),parser)
            def walk(el,path):
                if not isinstance(el.tag,str):return
                tag=etree.QName(el).localname
                p=path+'/'+tag
                shapes[p]+=1
                for ch in el:walk(ch,p)
            walk(r,'')
        keys=[e for e in r.iter() if isinstance(e.tag,str) and etree.QName(e).localname=='EncryptedKey']
        ids=[e.get('Id','') for e in keys]
        refs=[e.get('URI','') for e in r.iter() if isinstance(e.tag,str) and etree.QName(e).localname=='RetrievalMethod']
        print(json.dumps({'case':case,'shapes':dict(shapes),'key_id_present':[bool(i) for i in ids],'retrieval_local':[v.startswith('#') and v[1:] in ids for v in refs],'key_attributes':[sorted(e.attrib) for e in keys],'retrieval_attributes':[sorted(e.attrib) for e in r.iter() if isinstance(e.tag,str) and etree.QName(e).localname=='RetrievalMethod']},ensure_ascii=True))
