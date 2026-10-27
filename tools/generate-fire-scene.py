"""Continuous flame sheets with a natural texture, hot core, embers and thin smoke."""
from pathlib import Path
import json, math, runpy, struct, zlib, sys
ROOT=Path(__file__).resolve().parents[1]
ASSETS=ROOT/'runtime/src/main/resources/assets/vdfrunrender'

def flame_pixel(x,y):
    t=(.92-y)/1.86
    if not 0<t<1:return (1,.08,0,0)
    density=0;heat=0
    for offset,width,height,weight,phase in [(0,.50,1,.90,.2),(-.27,.28,.77,.55,2.3),(.25,.26,.64,.45,4.0)]:
        q=t/height
        if q>=1:continue
        spread=width*(1-q)**.65+.012
        center=offset*(1-.5*q)+.13*math.sin(5*q+phase)*q
        radial=abs(x-center)/spread
        coverage=weight*math.exp(-1.65*radial*radial)*math.sin(math.pi*q)**.65
        density+=coverage
        heat=max(heat,(1-.62*q-.40*min(1.5,radial))*min(1,coverage*4))
    palette=[(0,(.75,.025,0)),(.3,(1,.12,.002)),(.58,(1,.42,.015)),(.8,(1,.78,.12)),(1,(1,.99,.78))]
    heat=max(0,min(1,heat))
    for i in range(1,len(palette)):
        if heat<=palette[i][0]:
            lo,a=palette[i-1];hi,b=palette[i];f=(heat-lo)/(hi-lo)
            rgb=tuple(a[c]+(b[c]-a[c])*f for c in range(3));break
    edge=max(0,1-x*x)**.65
    foot=min(1,t/.16);foot=foot*foot*(3-2*foot)
    return (*rgb,min(.96,density)*edge*foot)

def texture():
    chunk=runpy.run_path(str(ROOT/'tools/generate-reference-sprites.py'))['chunk']
    size=128;data=bytearray()
    for row in range(size):
        data.append(0)
        for column in range(size):
            rgba=flame_pixel((column+.5-size/2)/(size/2),(row+.5-size/2)/(size/2))
            data.extend(round(max(0,min(1,v))*255) for v in rgba)
    png=b'\x89PNG\r\n\x1a\n'+chunk(b'IHDR',struct.pack('>IIBBBBB',size,size,8,6,0,0,0))+chunk(b'IDAT',zlib.compress(bytes(data),9))+chunk(b'IEND',b'')
    (ASSETS/'textures/vfx/fire_flame.png').write_bytes(png)

def curve(keys):return dict(interpolation='EASE_IN_OUT',keys=[dict(time=t,value=v) for t,v in keys])
def field(strength,seed):return dict(type='TURBULENCE',position=[0,0,0],axis=[0,1,0],radius=3,strength=strength,frequency=1.4,temporal_speed=.9,seed=seed)
def emitter(name,geometry,material,path,rate,life,pool,dimensions,velocity,variation,acceleration,drag,rotation,spin,size,opacity,color,seed,turbulence):
    return dict(id=name,role='CORE',geometry=geometry,material=material,path=path,drivers=[],emission=dict(
        burst_count=0,rate_per_second=rate,element_lifetime_seconds=12,
        motion=dict(spawn_shape='CYLINDER',dimensions=dimensions,velocity=velocity,velocity_variation=variation,acceleration=acceleration,drag=drag,seed=seed,
            initial_rotation_variation_radians=rotation,angular_velocity_radians_per_second=spin,angular_velocity_variation_radians_per_second=.15),
        particle_simulation=dict(capacity=pool,particle_lifetime_seconds=life,particle_lifetime_variation=.25,simulation_space='LOCAL',inherit_emitter_velocity=False,
            size_over_life=curve(size),opacity_over_life=curve(opacity),color_over_life=curve(color),force_fields=[field(turbulence,seed+1)])))

def build(procedural=False):
    if procedural:texture()
    texture_name='fire_flame.png' if procedural else 'fire_natural.png'
    if not (ASSETS/'textures/vfx'/texture_name).is_file():
        raise FileNotFoundError('Keep the generated fire_natural.png asset with the project; prompt is in tools/fire-natural-prompt.txt')
    doc=dict(vdf_version=1,id='vdfrunrender:audit/fire_plume',
        paths=[dict(id='base',kind='LINEAR',space='LOCAL',start=[0,-1.3,0],end=[0,-1.3,0]),dict(id='smoke_start',kind='LINEAR',space='LOCAL',start=[0,-.2,0],end=[0,-.2,0])],
        geometries=[dict(id='flame',kind='BILLBOARD',width=1.15,height=1.65),dict(id='core',kind='BILLBOARD',width=.65,height=1.15),dict(id='ember',kind='BILLBOARD',width=1,height=1),dict(id='smoke',kind='BILLBOARD',width=1.2,height=1.2)],
        materials=[dict(id='flame',texture='vdfrunrender:textures/vfx/'+texture_name,color=[1,1,1,.40],blend='ADDITIVE',lighting='FULLBRIGHT'),
            dict(id='core',texture='vdfrunrender:textures/vfx/'+texture_name,color=[1,.98,.8,.12],blend='ADDITIVE',lighting='FULLBRIGHT'),
            dict(id='ember',texture='vdfrunrender:textures/vfx/spark_soft.png',color=[1,.45,.06,.95],blend='ADDITIVE',lighting='FULLBRIGHT'),
            dict(id='smoke',texture='vdfrunrender:textures/vfx/smoke_soft.png',color=[.22,.19,.17,.20],blend='ALPHA',lighting='FULLBRIGHT')])
    doc['components']=[
        emitter('embers','ember','ember','base',10,1.6,48,[.6,.04,.6],[0,1.2,0],[.40,.3,.40],[0,-.35,0],.15,3.14,.35,
            [(0,.045),(.2,.036),(1,.008)],[(0,0),(.08,1),(.5,.65),(1,0)],
            [(0,[1,1,1,1]),(1,[1,.25,.03,0])],830,.08),
        emitter('thin_smoke','smoke','smoke','smoke_start',10,2.2,64,[.42,.04,.42],[0,.55,0],[.13,.12,.13],[0,.06,0],.25,2.0,-.12,
            [(0,.22),(.25,.65),(1,1.25)],[(0,0),(.2,.45),(.7,.2),(1,0)],
            [(0,[1,1,1,1]),(1,[.8,.8,.8,0])],840,.12)]
    # Keep the flame body alive throughout the burn. Only embers and smoke are emitted as particles.
    doc['metadata']=dict(procedural_profile='runrender:flame_flow')
    doc['geometries']=[dict(id='flame',kind='BILLBOARD',width=1.15,height=1.90),dict(id='side',kind='BILLBOARD',width=.92,height=1.70),
        dict(id='core',kind='BILLBOARD',width=.65,height=1.10),dict(id='ember',kind='BILLBOARD',width=1,height=1),dict(id='smoke',kind='BILLBOARD',width=1.2,height=1.2)]
    for material in doc['materials']:
        if material['id']=='flame':material['color'][3]=.80
        if material['id']=='core':material['color'][3]=.22
    doc['materials'].append(dict(id='side',texture='vdfrunrender:textures/vfx/'+texture_name,color=[1,.95,.8,.45],blend='ADDITIVE',lighting='FULLBRIGHT'))
    doc['paths']+= [dict(id='side_base',kind='LINEAR',space='LOCAL',start=[.09,-1.3,.025],end=[.09,-1.3,.025]),
        dict(id='core_base',kind='LINEAR',space='LOCAL',start=[-.04,-1.3,-.025],end=[-.04,-1.3,-.025])]
    for name,geometry,material,path,rotation,phase in [('flame_body','flame','flame','base',-.035,0),('flame_side','side','side','side_base',.06,1.7),('hot_core','core','core','core_base',0,3.1)]:
        keys=[]
        for frame in range(61):
            t=frame*.2;start=min(1,t/.35);end=min(1,max(0,(12-t)/.65))
            fade=start*start*(3-2*start)*end*end*(3-2*end)
            strength=.88+.09*math.sin(2.8*t+phase)+.03*math.sin(5.7*t+phase)
            keys.append(dict(time=round(t,6),value=fade*strength))
        doc['components'].append(dict(id=name,role='CORE',geometry=geometry,material=material,path=path,rotation=[0,0,rotation],
            drivers=[dict(property='material.opacity',clock='ELEMENT_AGE',interpolation='LINEAR',keys=keys)],
            emission=dict(burst_count=1,rate_per_second=0,element_lifetime_seconds=12)))
    doc['composition']=dict(initial_phase='burn',phases=[dict(id='burn',components=[c['id'] for c in doc['components']],completion=dict(kind='ALL_COMPONENTS'))],transitions=[])
    (ASSETS/'vdf/audit/fire_plume.vdf.json').write_text(json.dumps(doc,indent=2)+'\n',encoding='utf-8',newline='\r\n')
    print('fire_plume: 3 continuous flame sheets, 20 ember/smoke particles/sec, 112 pool slots, 12s; texture '+texture_name)
if __name__=='__main__':build(procedural='--procedural' in sys.argv)
