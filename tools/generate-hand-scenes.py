"""Hand-size variants; preserves approved source effects and their texture bytes."""
from pathlib import Path
import json
R=Path(__file__).resolve().parents[1]
def write(p,s):p.write_text(s,encoding='utf-8',newline='\r\n')
assets=R/'runtime/src/main/resources/assets/vdfrunrender/vdf/audit'
doc=json.loads((assets/'fire_plume.vdf.json').read_text());doc['id']='vdfrunrender:audit/fire_hand'
for path in doc['paths']:
 for key in ['start','end']:path[key]=[round(v*.35,9) for v in [path[key][0],path[key][1]+1.3,path[key][2]+.45]]
for geo in doc['geometries']:
 geo['width']*=.35;geo['height']*=.35
for c in doc['components']:
 emission=c['emission'];motion=emission.get('motion')
 if motion:
  for key in ['dimensions','velocity','velocity_variation','acceleration']:
   motion[key]=[round(v*.35,9) for v in motion[key]]
 sim=emission.get('particle_simulation')
 if sim:
  for f in sim.get('force_fields',[]):f['radius']*=.35;f['strength']*=.35;f['position']=[v*.35 for v in f['position']]
write(assets/'fire_hand.vdf.json',json.dumps(doc,indent=2)+'\n')
doc=json.loads((assets/'beam_billboard.vdf.json').read_text());doc['id']='vdfrunrender:audit/beam_hand'
for path in doc['paths']:
 path['start']=[0,0,0];path['end']=[0,0,0]
for c in doc['components']:
 c['drivers']=[d for d in c['drivers'] if d['property'] not in ['transform.rotation','transform.position']]
write(assets/'beam_hand.vdf.json',json.dumps(doc,indent=2)+'\n')
