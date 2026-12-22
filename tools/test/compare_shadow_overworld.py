"""Compares the shadow and overworld copies of a box block by block (default: an updraft cave's box; edit X0..Y1_).
Usage: compare_shadow_overworld.py <shadow region dir> <overworld region dir>. Needs anvil-parser2."""
import sys, collections
X0,X1,Z0,Z1,Y0_,Y1_=-560,-529,-116,-84,-170,-150
src=open(__import__('os').path.join(__import__('os').path.dirname(__file__), 'town_check.py')).read().split('AIR = ("air", {})')[0]
src=src.replace('Y0, Y1 = -2032, -1900',f'Y0, Y1 = {Y0_}, {Y1_}')
out={}
for where in sys.argv[1:]:
    blocks={}
    g={'__name__':'x'}
    sys.argv=["x",where,(X0+X1)//2,(Z0+Z1)//2,40]
    exec(src,g)
    out[where]=g['blocks']
a,b=[out[w] for w in out]
ore_a=sorted(k for k,v in a.items() if v[0]=='updraft_ore' and X0<=k[0]<=X1 and Z0<=k[2]<=Z1)
ore_b=sorted(k for k,v in b.items() if v[0]=='updraft_ore' and X0<=k[0]<=X1 and Z0<=k[2]<=Z1)
print("shadow ore:", ore_a); print("overworld ore:", ore_b)
c=collections.Counter(v[0] for k,v in b.items() if X0<=k[0]<=X1 and Z0<=k[2]<=Z1 and Y0_<=k[1]<=Y1_)
print("overworld blocks:", c.most_common(8))
# per section: how much differs
diff=collections.Counter()
for x in range(X0,X1+1):
    for z in range(Z0,Z1+1):
        for y in range(Y0_,Y1_+1):
            if a.get((x,y,z),("air",{}))[0]!=b.get((x,y,z),("air",{}))[0]: diff[(x>>4,y>>4,z>>4)]+=1
print("differing blocks per section:", dict(diff))
