"""Build the reference lightning strike from existing axial billboard segments.
A dedicated soft strip balances joint brightness without changing Core or the renderer.
"""
from pathlib import Path
import json, math, random, runpy

ROOT=Path(__file__).resolve().parents[1]
OUT=ROOT/'runtime/src/main/resources/assets/vdfrunrender/vdf/audit/lightning_strike.vdf.json'
STRIKES=4
PERIOD=1.8
PULSE=[(0,0),(.04,1),(.12,.48),(.18,.95),(.26,.12),(.34,.78),(.43,.16),(.55,0),(PERIOD,0)]

def opacity(multiplier,delay=0):
    keys=[dict(time=0,value=0)]
    for time,value in PULSE[1:]:
        keys.append(dict(time=min(PERIOD,time+delay),value=value*multiplier))
    return dict(property='material.opacity',clock='ELEMENT_AGE',interpolation='LINEAR',keys=keys)

def strip_alpha(x,y):
    # The nominal joint is 7% inside the overlapped strip. Each neighbor contributes half there.
    cross=math.exp(-(x/.38)**2)*max(0,1-abs(x))**.25
    ends=min(1,max(0,(1-abs(y))*(1.14/.28)))
    return cross*ends

def build():
    sprites=runpy.run_path(str(ROOT/'tools/generate-reference-sprites.py'))
    sprites['make']('lightning_strip.png',strip_alpha,128)
    doc=dict(vdf_version=1,id='vdfrunrender:audit/lightning_strike',
        metadata=dict(effect_kind='BEAM',procedural_profile='runrender:axial_beam'),
        paths=[],
        geometries=[],materials=[
            dict(id='electric_glow',texture='vdfrunrender:textures/vfx/lightning_strip.png',color=[.10,.42,1,.68],blend='ADDITIVE',lighting='FULLBRIGHT'),
            dict(id='electric_core',texture='vdfrunrender:textures/vfx/lightning_strip.png',color=[.72,.90,1,1],blend='ADDITIVE',lighting='FULLBRIGHT')],components=[],
        composition=dict(initial_phase='strike_1',phases=[],transitions=[]))
    for strike in range(STRIKES):
        rng=random.Random(11973+strike*47);points=[]
        for index in range(15):
            t=index/14
            x=0 if index in (0,14) else rng.uniform(-.42,.42)
            z=0 if index in (0,14) else rng.uniform(-.22,.22)
            points.append((x,5.6-7.15*t,z))
        segments=[(points[i],points[i+1],1,0) for i in range(14)]
        for branch,index in enumerate((3,6,9)):
            start=points[index];sign=-1 if (branch+strike)%2==0 else 1
            target=(start[0]+sign*rng.uniform(1.15,1.75),start[1]-rng.uniform(1.2,1.9),start[2]+rng.uniform(-.65,.65))
            previous=start
            for part in range(1,5):
                t=part/4
                end=tuple(start[a]+(target[a]-start[a])*t+(rng.uniform(-.16,.16) if a!=1 and part<4 else 0) for a in range(3))
                segments.append((previous,end,.62-.09*part,.025+branch*.015));previous=end
        members=[]
        for index,(start,end,width,delay) in enumerate(segments):
            delta=tuple(end[a]-start[a] for a in range(3));length=math.sqrt(sum(v*v for v in delta))
            axis=tuple(v/length for v in delta)
            rotation=[math.atan2(-axis[1],axis[2]),math.asin(max(-1,min(1,axis[0]))),0]
            # Slight overlap compensates for the existing beam PNG's soft longitudinal ends.
            origin=[start[a]-.07*delta[a] for a in range(3)]
            # A local path rotates placement and direction together. Component offsets are WORLD in Core.
            path_id=f's{strike+1}_{index:02d}_start'
            doc['paths'].append(dict(id=path_id,kind='LINEAR',space='LOCAL',start=origin,end=origin))
            for layer,diameter in [('glow',.42),('core',.08)]:
                name=f's{strike+1}_{index:02d}_{layer}';members.append(name)
                doc['geometries'].append(dict(id=name,kind='BILLBOARD',width=max(.06,diameter*width) if layer=='core' else diameter*width,height=length*1.14))
                doc['components'].append(dict(id=name,role='CORE',geometry=name,material='electric_'+layer,path=path_id,
                    rotation=rotation,drivers=[opacity(1 if width==1 else .8,delay)],
                    emission=dict(burst_count=1,rate_per_second=0,element_lifetime_seconds=PERIOD)))
        phase=f'strike_{strike+1}'
        doc['composition']['phases'].append(dict(id=phase,components=members,completion=dict(kind='ALL_COMPONENTS')))
        if strike:
            doc['composition']['transitions'].append(dict(id=f'next_{strike}',**{'from':f'strike_{strike}'},to=phase,trigger=dict(kind='PHASE_COMPLETE')))
    OUT.write_text(json.dumps(doc,indent=2)+'\n',encoding='utf-8',newline='\r\n')
    print(f'{OUT.name}: {STRIKES} strikes, {len(doc["components"])} components, {STRIKES*PERIOD:g}s')

if __name__=='__main__':
    build()
