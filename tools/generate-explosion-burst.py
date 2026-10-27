"""Short explosion assembled from existing soft sprites, world-space particles and spark ribbons."""
from pathlib import Path
import json,math
ROOT=Path(__file__).resolve().parents[1]
OUT=ROOT/'runtime/src/main/resources/assets/vdfrunrender/vdf/audit'
def curve(keys):return dict(interpolation='LINEAR',keys=[dict(time=t,value=v) for t,v in keys])
def driver(prop,keys):return dict(property=prop,clock='ELEMENT_AGE',**curve(keys))
def build():
    doc=dict(vdf_version=1,id='vdfrunrender:audit/explosion_burst',metadata=dict(effect_kind='IMPACT'),paths=[],geometries=[],materials=[],components=[])
    def path(name,pos):doc['paths'].append(dict(id=name,kind='LINEAR',space='LOCAL',start=pos,end=pos))
    path('base',[0,.08,0]);path('fire_origin',[0,.42,0]);path('smoke_origin',[0,.36,0])
    for name,width,height in [('sprite',1,1),('flame',1.5,.95),('flash',2.2,1.4)]:
        doc['geometries'].append(dict(id=name,kind='BILLBOARD',width=width,height=height))
    def material(name,texture,color,blend):
        doc['materials'].append(dict(id=name,texture='vdfrunrender:textures/vfx/'+texture+'.png',color=color,blend=blend,lighting='FULLBRIGHT'))
    material('smoke','smoke_soft',[.17,.16,.15,1],'ALPHA')
    material('haze','smoke_soft',[.32,.30,.28,.65],'ALPHA')
    material('fire','fire_natural',[1,.95,.75,.8],'ADDITIVE')
    material('flash','smoke_soft',[1,.79,.28,.8],'ADDITIVE')
    material('embers','spark_soft',[1,.58,.10,1],'ADDITIVE')
    material('jets','beam_soft',[1,.65,.16,.95],'ADDITIVE')
    def emitter(name,geometry,mat,origin,burst,rate,duration,pool,life,variation,dimensions,velocity,spread,acceleration,drag,size,opacity,seed,turbulence=0):
        motion=dict(spawn_shape='SPHERE',dimensions=dimensions,velocity=velocity,velocity_variation=spread,acceleration=acceleration,drag=drag,seed=seed,
            initial_rotation_variation_radians=math.pi,angular_velocity_radians_per_second=0 if name=='fire' else .18,
            angular_velocity_variation_radians_per_second=.1)
        if name in ('dark_smoke','soft_edge','fire'):motion['radial_speed']=.7 if name=='fire' else .55
        fields=[]
        if turbulence:fields=[dict(type='TURBULENCE',position=[0,0,0],axis=[0,1,0],radius=4,strength=turbulence,frequency=1.4,temporal_speed=1,seed=seed+1)]
        doc['components'].append(dict(id=name,role='CORE',geometry=geometry,material=mat,path=origin,drivers=[],emission=dict(burst_count=burst,rate_per_second=rate,element_lifetime_seconds=duration,motion=motion,
            particle_simulation=dict(capacity=pool,particle_lifetime_seconds=life,particle_lifetime_variation=variation,simulation_space='WORLD',inherit_emitter_velocity=False,
                size_over_life=curve(size),opacity_over_life=curve(opacity),force_fields=fields))))
    emitter('dark_smoke','sprite','smoke','smoke_origin',14,30,.22,48,1.5,.12,[.7,.3,.7],[0,.8,0],[.8,.45,.8],[0,.4,0],.7,
        [(0,.3),(.14,.85),(.45,1.15),(1,1.4)],[(0,0),(.045,.42),(.3,.5),(.65,.3),(1,0)],498,.22)
    emitter('soft_edge','sprite','haze','smoke_origin',10,25,.2,32,1.4,.12,[.85,.3,.85],[0,.7,0],[.8,.4,.8],[0,.3,0],.6,
        [(0,.25),(.2,.8),(.55,1.1),(1,1.4)],[(0,0),(.08,.3),(.45,.24),(1,0)],533,.17)
    emitter('fire','flame','fire','fire_origin',10,60,.12,32,.22,.2,[.75,.15,.65],[0,.35,0],[.8,.4,.8],[0,.2,0],.8,
        [(0,.25),(.12,.9),(.45,1.05),(1,.5)],[(0,.75),(.1,.85),(.4,.6),(1,0)],811)
    emitter('embers','sprite','embers','base',70,180,.22,128,.65,.4,[.3,.16,.3],[0,1.5,0],[1.55,1.2,1.55],[0,-3.5,0],.4,
        [(0,.13),(.35,.095),(1,.025)],[(0,1),(.5,.9),(.8,.4),(1,0)],604)
    doc['components'].append(dict(id='flash',role='CORE',geometry='flash',material='flash',path='base',
        drivers=[driver('transform.scale',[(0,[.3,.3,.3]),(.025,[1,1,1]),(.18,[1.2,1.2,1.2])]),driver('material.opacity',[(0,.7),(.02,1),(.08,.5),(.18,0)])],
        emission=dict(burst_count=1,rate_per_second=0,element_lifetime_seconds=.18)))
    doc['geometries'].append(dict(id='jet',kind='RIBBON',facing='CAMERA',smooth=True,max_points=64,point_spacing=.018,lifetime=.2,
        width_over_life=curve([(0,.045),(.35,.03),(1,0)]),color_over_life=curve([(0,[1,1,.8,1]),(.4,[1,.75,.25,.7]),(1,[1,.35,.05,0])])))
    for i in range(7):
        angle=2*math.pi*i/7+.35;speed=[1.3,1.7,1.2,2.0,1.5,1.9,1.1][i];up=[3.5,4.8,3.9,3.1,4.3,3.7,5.1][i]
        flight=[.55,.65,.6,.52,.62,.58,.69][i];delay=[0,.025,.04,.015,.055,.035,.02][i]
        keys=[]
        for step in range(37):
            t=flight*step/36
            keys.append((round(delay+t,7),[speed*math.cos(angle)*t,.06+up*t-2.5*t*t,speed*math.sin(angle)*t]))
        if delay:keys.insert(0,(0,[0,.06,0]))
        doc['components'].append(dict(id='jet_'+str(i),role='CORE',geometry='jet',material='jets',path='base',
            drivers=[driver('transform.position',keys),driver('material.opacity',[(0,0),(delay+.015,1),(delay+flight*.7,.85),(delay+flight,0)])],
            emission=dict(burst_count=1,rate_per_second=0,element_lifetime_seconds=round(delay+flight,7))))
    doc['composition']=dict(initial_phase='burst',phases=[dict(id='burst',components=[c['id'] for c in doc['components']],completion=dict(kind='ALL_COMPONENTS'))],transitions=[])
    (OUT/'explosion_burst.vdf.json').write_text(json.dumps(doc,indent=2)+'\n',encoding='utf-8',newline='\r\n')
    print('explosion_burst: existing sprites, 240 configured particle slots, 7 spark ribbons / 448 points; no solid smoke geometry.')
if __name__=='__main__':build()
