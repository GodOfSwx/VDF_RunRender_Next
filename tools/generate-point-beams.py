"""Point-to-point beams using existing beam/soft marker textures and independent Core endpoints."""
from pathlib import Path
import json,math
ROOT=Path(__file__).resolve().parents[1]
OUT=ROOT/'runtime/src/main/resources/assets/vdfrunrender/vdf/audit'
def driver(prop,keys):return dict(property=prop,clock='ELEMENT_AGE',interpolation='LINEAR',keys=[dict(time=t,value=v) for t,v in keys])
def scene(name,moving):
    doc=dict(vdf_version=1,id='vdfrunrender:audit/'+name,metadata=dict(effect_kind='BEAM',procedural_profile='runrender:point_beam'),
        paths=[dict(id='origin',kind='LINEAR',space='LOCAL',start=[0,0,0],end=[0,0,0])],geometries=[],materials=[],components=[])
    for name_,width,height,texture,color in [('beam_source',.2,.2,'smoke_soft',[.1,.7,1,1]),('beam_target',.2,.2,'smoke_soft',[1,.45,.1,1]),('glow',.46,1,'beam_soft',[.08,.55,1,.55]),('core',.12,1,'beam_soft',[.65,.9,1,.95])]:
        doc['geometries'].append(dict(id=name_,kind='BILLBOARD',width=width,height=height))
        doc['materials'].append(dict(id=name_,texture='vdfrunrender:textures/vfx/'+texture+'.png',color=color,blend='ADDITIVE',lighting='FULLBRIGHT'))
        endpoint_path='origin'
        if name_=='beam_source':
            endpoint_path='source_path'
            doc['paths'].append(dict(id=endpoint_path,kind='ORBIT',space='LOCAL',center=[-2,0,1],radius=.5,turns=2.3,axis='Y',start_angle=0) if moving else dict(id=endpoint_path,kind='LINEAR',space='LOCAL',start=[-2,0,1],end=[-2,0,1]))
        if name_=='beam_target':
            endpoint_path='target_path'
            doc['paths'].append(dict(id=endpoint_path,kind='ORBIT',space='LOCAL',center=[2,.6,3],radius=.9,turns=1.7,axis='Z',start_angle=.4) if moving else dict(id=endpoint_path,kind='LINEAR',space='LOCAL',start=[2,.8,3],end=[2,.8,3]))
        drivers=[driver('material.opacity',[(0,0),(.18,1),(11.5,1),(12,0)])]
        if endpoint_path=='origin':drivers.append(driver('transform.scale',[(0,[.05,1,1]),(.18,[1,1,1]),(11.5,[1,1,1]),(12,[.05,1,1])]))
        doc['components'].append(dict(id=name_,role='CORE',path=endpoint_path,geometry=name_,material=name_,drivers=drivers,emission=dict(burst_count=1,rate_per_second=0,element_lifetime_seconds=12)))
    doc['composition']=dict(initial_phase='beam',phases=[dict(id='beam',components=[c['id'] for c in doc['components']],completion=dict(kind='ALL_COMPONENTS'))],transitions=[])
    (OUT/(name+'.vdf.json')).write_text(json.dumps(doc,indent=2)+'\n',encoding='utf-8',newline='\r\n')
if __name__=='__main__':
    scene('beam_points_fixed',False);scene('beam_points_moving',True)
    print('Added two 12s point-to-point beam demos; source/target markers, glow/core, existing PNGs.')
