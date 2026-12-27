"""Faux téléphone pour les essais sur Windows : noms et messages inventés."""
import asyncio,base64,json,os,sys,time,io,websockets
from cryptography.hazmat.primitives.ciphers.aead import AESGCM
from cryptography.hazmat.primitives.kdf.hkdf import HKDF
from cryptography.hazmat.primitives import hashes
POUSSE=sys.argv[2]
q=json.loads(base64.urlsafe_b64decode(sys.argv[1][6:]+'=='))
now=int(time.time()*1000); H=3600e3; J=24*H
from PIL import Image, ImageDraw
im=Image.new('RGB',(640,420),(90,160,190)); d=ImageDraw.Draw(im); d.rectangle((0,260,640,420),fill=(225,200,140)); d.ellipse((470,50,550,130),fill=(255,220,90)); b=io.BytesIO(); im.save(b,'JPEG'); IMG=base64.b64encode(b.getvalue()).decode()
def m(k,s,dt,t,imgs=(),de='',autres=0): return dict(cle=k,sens=s,date=int(now-dt),texte=t,images=list(imgs),autres=autres,de=de)
F={1:dict(nom='Léa Martin',nums=['0639981204'],nonlus=1),2:dict(nom='Papa',nums=['0639984517'],nonlus=0),3:dict(nom='Chronopost',nums=['Chronopost'],nonlus=1),4:dict(nom='Hugo, Inès, Sam',nums=['0601','0602','0603'],nonlus=0),5:dict(nom='06 39 98 77 60',nums=['0639987760'],nonlus=0)}
M={1:[m('s1','recu',J+3*H,'T\'as fini l\'exposé d\'histoire ?'),m('s2','envoye',J+2.9*H,'Presque, il me manque la conclusion'),m('s3','envoye',J+2.89*H,'Je te l\'envoie ce soir'),m('m1','recu',5*H,'Regarde la vue à Sète ce matin',['p7']),m('s4','recu',4.95*H,'On y va demain ?'),m('s5','envoye',4*H,'Grave ! 14 h devant la gare, ça te va ?'),m('s6','echec',3.9*H,'Je ramène le ballon'),m('s7','recu',60e3,'Parfait, à demain')],
2:[m('s8','recu',J*2,'Tu rentres à quelle heure ?'),m('s9','envoye',J*2-6e5,'Vers 19 h')],
3:[m('s10','recu',7*H,'Votre colis sera livré demain entre 9 h et 12 h.')],
4:[m('m2','recu',J*3,'Ciné samedi ?',de='Hugo'),m('m3','recu',J*3-6e4,'Je suis partante',de='Inès')],
5:[m('s%d'%(100+i),'recu' if i%3 else 'envoye',J*20-i*H,'Message numéro %d'%i) for i in range(130)]}
async def main():
  async with websockets.connect('ws://127.0.0.1:47800/lien',max_size=None) as ws:
    n=os.urandom(16); await ws.send(json.dumps({'id':q['i'],'n':base64.b64encode(n).decode()}))
    r=json.loads(await ws.recv()); k=HKDF(hashes.SHA256(),64,n+base64.b64decode(r['n']),b'echo-system v1').derive(base64.b64decode(q['k']))
    E,D=AESGCM(k[:32]),AESGCM(k[32:]); c=[0,0]
    async def env(o):
      x=c[0]; c[0]+=1; await ws.send(E.encrypt(x.to_bytes(12,'big'),json.dumps(o).encode(),None))
    async def rec():
      b=await ws.recv(); x=c[1]; c[1]+=1; return json.loads(D.decrypt(x.to_bytes(12,'big'),b,None))
    await env({'ev':'bonjour','p':{'nom':'Xiaomi 14T'}}); print('PC',await rec(),flush=True)
    async def rep(p):
      a=p.get('p',{}); mm=p['m']; e=None; r=None
      if mm=='fils': r=sorted([dict(id=i,**f,extrait=M[i][-1]['texte'],date=M[i][-1]['date']) for i,f in F.items()],key=lambda f:-f['date'])
      elif mm=='messages':
        l=sorted(M[a['fil']],key=lambda x:-x['date']); l=[x for x in l if not a['avant'] or x['date']<=a['avant']]; r=dict(liste=l[:50],suite=len(l)>50)
      elif mm=='image': r=dict(type='image/jpeg',b=IMG)
      elif mm=='contacts': r=[dict(nom='Léa Martin',num='06 39 98 12 04'),dict(nom='Mamie',num='0465712208'),dict(nom='Maxime',num='0639985112')]
      elif mm=='envoyer':
        await asyncio.sleep(1)
        if 'rate' in a['texte']: e='Pas de réseau mobile.'
        else:
          i=next((i for i,f in F.items() if f['nums'][0][-8:]==a['a'][-8:]),None)
          if i is None: i=len(F)+1; F[i]=dict(nom=a['a'],nums=[a['a']],nonlus=0); M[i]=[]
          M[i].append(dict(m('x%d'%time.time_ns(),'envoye',0,a['texte']),date=int(time.time()*1000))); r={'ok':True}
      await env({'id':p['id'],**({'e':e} if e else {'r':r})})
      if mm=='envoyer' and not e: await env({'ev':'change'})
    async def pousser():
      while not os.path.exists(POUSSE): await asyncio.sleep(.2)
      M[2].append(dict(m('s99','recu',0,'Tu passes prendre le pain ?'),date=int(time.time()*1000))); F[2]['nonlus']=1
      await env({'ev':'recu','p':{'fil':2,'nom':'Papa','texte':'Tu passes prendre le pain ?'}}); await env({'ev':'change'})
    asyncio.create_task(pousser())
    while True: asyncio.create_task(rep(await rec()))
asyncio.run(main())
