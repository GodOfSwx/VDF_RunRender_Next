"""Native camera RIBBON references using the existing beam texture; no old asset changes."""
from pathlib import Path
import json,math
ROOT=Path(__file__).resolve().parents[1]
ASSETS=ROOT/'runtime/src/main/resources/assets/vdfrunrender/vdf/audit'
def curve(keys):return dict(interpolation='LINEAR',keys=[dict(time=t,value=v) for t,v in keys])
def build(name,moving):
    doc=dict(vdf_version=1,id='vdfrunrender:audit/'+name,paths=[dict(id='origin',kind='LINEAR',space='LOCAL',start=[0,0,.08] if not moving else [0,0,0],end=[0,0,.08] if not moving else [0,0,0])])
    doc['geometries']=[];doc['materials']=[];doc['components']=[]
    for layer,width,color in [('glow',.24,[.06,.42,1,.48]),('core',.055,[.65,.90,1,.95])]:
        doc['geometries'].append(dict(id=layer,kind='RIBBON',max_points=256,point_spacing=.025,lifetime=.45,facing='CAMERA',smooth=True,
            width_over_life=curve([(0,width),(.25,width*.85),(.7,width*.3),(1,0)]),color_over_life=curve([(0,[1,1,1,1]),(.35,[1,1,1,.8]),(1,[.5,.75,1,0])])))
        doc['materials'].append(dict(id=layer,texture='vdfrunrender:textures/vfx/beam_soft.png',color=color,blend='ADDITIVE',lighting='FULLBRIGHT'))
        drivers=[]
        if moving:
            keys=[]
            for i in range(121):
                t=i*.1;a=t*math.pi*1.3
                keys.append(dict(time=round(t,6),value=[1.1*math.cos(a),.3*math.sin(a*2),1.1*math.sin(a)]))
            drivers.append(dict(property='transform.position',clock='ELEMENT_AGE',interpolation='EASE_IN_OUT',keys=keys))
        doc['components'].append(dict(id=layer,role='CORE',geometry=layer,material=layer,path='origin',drivers=drivers,emission=dict(burst_count=1,rate_per_second=0,element_lifetime_seconds=12)))
    doc['composition']=dict(initial_phase='trail',phases=[dict(id='trail',components=['glow','core'],completion=dict(kind='ALL_COMPONENTS'))],transitions=[])
    (ASSETS/(name+'.vdf.json')).write_text(json.dumps(doc,indent=2)+'\n',encoding='utf-8',newline='\r\n')
if __name__=='__main__':
    build('trail_hand',False)
    build('trail_orbit',True)
    print('trail_hand and trail_orbit: native camera RIBBON, 2 layers, 512 points, .45s tail.')
