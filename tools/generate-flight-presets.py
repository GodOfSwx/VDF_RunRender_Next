"""Emit short references only. Shared Quick visual is edited in vfx_templates/projectile_blue.json."""
from pathlib import Path
import json
ROOT=Path(__file__).resolve().parents[1]
OUT=ROOT/'runtime/src/main/resources/assets/vdfrunrender/vdf/audit'
for name,kind in [('projectile_sparks','LINEAR'),('projectile_explosion','LINEAR'),('projectile_arc_sparks','ARC'),('projectile_arc_explosion','ARC'),('motion_spiral','SPIRAL'),('motion_helix','HELIX'),('motion_zigzag','ZIGZAG'),('motion_zigzag_smooth','ZIGZAG_SMOOTH')]:
    motion=dict(kind=kind,range=8,speed=8)
    if kind=='ARC':motion['height']=3
    if kind in ['HELIX','SPIRAL']:motion.update(radius=.75,turns=3)
    if kind.startswith('ZIGZAG'):motion.update(amplitude=.8,bends=7)
    extra={}
    if name.endswith('explosion'):extra['impact']='vdfrunrender:audit/explosion_burst'
    if name.startswith('motion_'):extra['tail_seconds']=.2
    lines=['{','  "vdf_version": 1','  "id": '+json.dumps('vdfrunrender:audit/'+name),'  "runrender": {','    "template": "vdfrunrender:projectile_blue"','    "motion": '+json.dumps(motion,separators=(', ',': '))]
    # Keep logical records on one line while preserving readable object structure.
    lines[1]+=',';lines[2]+=',';lines[4]+=','
    if extra:lines[5]+=','
    for i,(k,v) in enumerate(extra.items()):lines.append('    '+json.dumps(k)+': '+json.dumps(v)+(',' if i<len(extra)-1 else ''))
    lines+=['  }','}'];(OUT/(name+'.vdf.json')).write_text('\n'.join(lines)+'\n',encoding='utf-8',newline='\r\n')
print('Updated eight compact flight presets; shared visual and explosion asset preserved.')
