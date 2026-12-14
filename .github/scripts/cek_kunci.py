import struct,sys,hashlib
d=open(sys.argv[1],'rb').read()
eocd=d.rfind(b'PK\x05\x06'); cd=struct.unpack('<I',d[eocd+16:eocd+20])[0]
assert d[cd-16:cd]==b'APK Sig Block 42'
sz=struct.unpack('<Q',d[cd-24:cd-16])[0]; st=cd-sz-8; p=st+8
while p<cd-24:
  ln,=struct.unpack('<Q',d[p:p+8]); idv,=struct.unpack('<I',d[p+8:p+12]); v=d[p+12:p+8+ln]
  if idv in (0x7109871a,0xf05368c0):
    # signers seq -> signer -> signed data -> digests, certs
    o=8
    sdl,=struct.unpack('<I',v[o:o+4]); sd=v[o+4:o+4+sdl]
    q=0; dl,=struct.unpack('<I',sd[q:q+4]); q+=4+dl
    cl,=struct.unpack('<I',sd[q:q+4]); q+=4; c1,=struct.unpack('<I',sd[q:q+4]); cert=sd[q+4:q+4+c1]
    print(hex(idv),hashlib.sha256(cert).hexdigest())
  p+=8+ln
