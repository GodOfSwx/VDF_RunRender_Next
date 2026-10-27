from pathlib import Path
import math, struct, zlib
ROOT=Path(__file__).resolve().parents[1]/'runtime/src/main/resources/assets/vdfrunrender/textures/vfx'
def chunk(kind,data):return struct.pack('>I',len(data))+kind+data+struct.pack('>I',zlib.crc32(kind+data)&0xffffffff)
def make(name,alpha,size=64):
    raw=bytearray()
    for y in range(size):
        raw.append(0)
        for x in range(size):
            px=(x+.5-size/2)/(size/2);py=(y+.5-size/2)/(size/2)
            a=max(0,min(1,alpha(px,py)))
            raw.extend((255,255,255,round(a*255)))
    data=b'\x89PNG\r\n\x1a\n'+chunk(b'IHDR',struct.pack('>IIBBBBB',size,size,8,6,0,0,0))+chunk(b'IDAT',zlib.compress(bytes(raw),9))+chunk(b'IEND',b'')
    ROOT.mkdir(parents=True,exist_ok=True);(ROOT/name).write_bytes(data)
def spark(x,y):
    r=math.hypot(x,y);fade=max(0,1-r)**2
    return min(1,math.exp(-((x/.085)**2+(y/.5)**2))+0.65*math.exp(-((x/.32)**2+(y/.08)**2)))*fade

def smoke(x,y):
    value=0
    for cx,cy,s,w in [(-.27,.15,.34,.52),(.18,-.2,.38,.6),(.23,.23,.28,.4),(-.2,-.25,.25,.4),(0,0,.44,.35)]:
        value+=w*math.exp(-((x-cx)**2+(y-cy)**2)/(s*s))
    return min(1,value)*max(0,1-math.hypot(x,y))**.6

def ring(x,y):
    r=math.hypot(x,y);angle=math.atan2(y,x)
    rim=math.exp(-((r-.68)/.065)**2)
    segments=.14+.86*(.5+.5*math.cos(6*angle))**3
    head=.4*math.exp(-((x-.68)/.12)**2-(y/.12)**2)
    return min(1,rim*segments+head)*min(1,max(0,(1-r)*6))
def beam(x,y):
    cross=math.exp(-(x/.32)**2)*max(0,1-abs(x))**.25
    end=min(1,max(0,(1-abs(y))*12));end=end*end*(3-2*end)
    return cross*end

def aura(x,y):
    # Broad, low-frequency vapor density: no narrow filaments or hard circular outline.
    wx=x+.10*math.sin(2.8*y+.4);wy=y+.08*math.sin(3.1*x-1.1)
    value=0
    for cx,cy,sx,sy,weight in [(-.18,.15,.52,.64,.52),(.22,-.22,.48,.56,.43),(.05,.30,.65,.43,.24)]:
        value+=weight*math.exp(-((wx-cx)/sx)**2-((wy-cy)/sy)**2)
    edge=max(0,1-x*x)**2*max(0,1-y*y)**2
    return min(1,value)*edge

if __name__=='__main__':
    make('spark_soft.png',spark);make('smoke_soft.png',smoke);make('ring_soft.png',ring);make('beam_soft.png',beam);make('aura_wisp.png',aura,128)
