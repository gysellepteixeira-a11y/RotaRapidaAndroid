"""V92: trace exact OCR task intervals and synchronous stages, no OCR policy changes."""
from pathlib import Path
from hashlib import sha256
import re
import xml.etree.ElementTree as ET

def once(s,a,b):
    assert s.count(a)==1, (a[:120], s.count(a))
    return s.replace(a,b,1)

def wrap_function(s,name,tag):
    # Match one 4-space member and find braces, respecting Kotlin strings/comments.
    m=re.search(r'(?m)^    private fun '+re.escape(name)+r'\s*\(',s)
    assert m, name
    opening=s.index('{',m.end())
    depth=0
    in_string=False
    in_char=False
    escaped=False
    line_comment=False
    block_comment=False
    triple=False
    end=None
    i=opening
    while i<len(s):
        c=s[i]; n=s[i:i+3]
        if line_comment:
            if c=='\n': line_comment=False
        elif block_comment:
            if s[i:i+2]=='*/': block_comment=False; i+=1
        elif triple:
            if n=='"""': triple=False; i+=2
        elif in_string or in_char:
            if escaped: escaped=False
            elif c=='\\': escaped=True
            elif (in_string and c=='"') or (in_char and c=="'"):
                in_string=False; in_char=False
        elif s[i:i+2]=='//': line_comment=True; i+=1
        elif s[i:i+2]=='/*': block_comment=True; i+=1
        elif n=='"""': triple=True; i+=2
        elif c=='"': in_string=True
        elif c=="'": in_char=True
        elif c=='{': depth+=1
        elif c=='}':
            depth-=1
            if depth==0: end=i;break
        i+=1
    assert end is not None,name
    inner=s[opening+1:end]
    # Control flow is unchanged, including early returns and exceptions.
    replacement=('\n        android.os.Trace.beginSection("'+tag+'")\n'
                 '        try {'+inner+'\n'
                 '        } finally { android.os.Trace.endSection() }\n    ')
    return s[:opening+1]+replacement+s[end:]

gpath=Path('app/build.gradle.kts')
spath=Path('app/src/main/res/values/strings.xml')
kpath=Path('app/src/main/java/com/gy/rotarapida/WhatsRouteAccessibilityService.kt')
g=gpath.read_text(encoding='utf-8')
strings=spath.read_text(encoding='utf-8')
s=kpath.read_text(encoding='utf-8')
original=s
all_other={str(p):sha256(p.read_bytes()).hexdigest() for p in Path('app/src/main/java').rglob('*.kt') if p!=kpath}
assert 'V91 IMAGEM |' in s and 'V91 BUILD |' in s
assert 'applicationIdSuffix = ".s24releasev91"' in g
assert 'isDebuggable = false' in g and 'isMinifyEnabled = false' in g
g=once(g,'applicationIdSuffix = ".s24releasev91"','applicationIdSuffix = ".s24tracev92"')
g=once(g,'        versionCode = 91\n','        versionCode = 92\n')
g=once(g,'        versionName = "91.0"\n','        versionName = "92.0"\n')
strings=once(strings,'Rota Rápida (S24 V91)</string>','Rota Rápida (S24 V92 TRACE)</string>')
strings=once(strings,'Rota Rápida (S24 V91) — WhatsApp','Rota Rápida (S24 V92 TRACE) — WhatsApp')
ET.fromstring(strings)

# Guard against a mismatched codebase: all genuine ML Kit calls must have known owners.
function_matches=list(re.finditer(r'(?m)^    private fun (\w+)\s*\(',s))
assert function_matches
call_positions=[m.start() for m in re.finditer(r'\brecognizer\.process\(',s)]
assert 4 <=len(call_positions)<=10, len(call_positions)
mapping={
    'readDenseBairroFirst': 'RR92_OCR_BAIRRO',
    'readDenseCageOnly': 'RR92_OCR_GAIOLA',
    'readMediaUltraThinV59': 'RR92_OCR_ULTRA',
    'readMediaOriginalFull': 'RR92_OCR_FULL',
    'warmUpRecognizer': 'RR92_OCR_WARM',
    'keepOcrEngineWarm': 'RR92_OCR_WARM',
    'runOcrWarmV66': 'RR92_OCR_WARM',
    'readDenseFullFallback': 'RR92_OCR_FULL',
    'readMediaEnhanced': 'RR92_OCR_ENHANCED',
}
changes=[]
for pos in call_positions:
    owners=[m.group(1) for m in function_matches if m.start()<pos]
    assert owners
    owner=owners[-1]
    label=mapping.get(owner, 'RR92_OCR_OTHER')
    if owner not in mapping: print('WARN: additional OCR owner:',owner)
    changes.append((pos,owner,label))
print('V92 OCR sites:',[(owner,label) for _,owner,label in changes])
assert {'RR92_OCR_BAIRRO','RR92_OCR_GAIOLA','RR92_OCR_ULTRA','RR92_OCR_FULL'} <= {x[2] for x in changes}
# Replacement is length-different: work backward in source.
for pos,owner,label in reversed(changes):
    token='recognizer.process('
    assert s[pos:pos+len(token)]==token
    s=s[:pos]+'traceOcrV92("'+label+'", '+s[pos+len(token):]

helper='''
    // V92 trace spans are asynchronous because ML Kit finishes on another thread.
    // These sections only annotate Task lifetime; inference, selection and send unchanged.
    private val v92TraceSequence = java.util.concurrent.atomic.AtomicInteger(0)
    private fun traceOcrV92(
        label: String,
        image: com.google.mlkit.vision.common.InputImage
    ): com.google.android.gms.tasks.Task<com.google.mlkit.vision.text.Text> {
        val cookie = v92TraceSequence.incrementAndGet()
        android.os.Trace.beginAsyncSection(label, cookie)
        try {
            val task = recognizer.process(image)
            task.addOnCompleteListener {
                android.os.Trace.endAsyncSection(label, cookie)
            }
            return task
        } catch (error: Throwable) {
            android.os.Trace.endAsyncSection(label, cookie)
            throw error
        }
    }

'''
anchor='    private var v91SourceWidth = 0\n'
s=once(s,anchor,helper+anchor)
s=wrap_function(s,'decodeMediaV82','RR92_DECODE')
s=wrap_function(s,'detectLargeTableCrop','RR92_DETECT')
# Only the bounded synchronous preparation methods get synchronous slices.
# The OCR task lifetime is separately traced by traceOcrV92.
for name,label in [('readMediaLargeColorCrop','RR92_DENSE_PREP')]:
    s=wrap_function(s,name,label)

diag_anchor='            appendLine("V91 IMAGEM | original="+v91SourceWidth'
assert s.count(diag_anchor)==1
# Append a clearly identifiable marker adjacent to the unchanged V91 geometry line.
line_end=s.index('\n',s.index(diag_anchor))
s=s[:line_end+1]+'            appendLine("V92 PERFETTO | async=OCR_BAIRRO,OCR_GAIOLA,OCR_ULTRA,OCR_FULL,OCR_WARM | sync=DECODE,DETECT,DENSE_PREP | politicaOCR=V91_INALTERADA")\n'+s[line_end+1:]
assert s.count('recognizer.process(')==1 # only inside transparent tracing helper
assert s.count('traceOcrV92("')==len(changes)
assert 'sendSmsOnlyV664(' not in s
assert 'readMediaOriginalFull(media, source)' in s
assert all_other=={str(p):sha256(p.read_bytes()).hexdigest() for p in Path('app/src/main/java').rglob('*.kt') if p!=kpath}
# Keep all non-service Kotlin sources and config dependencies untouched.
assert g.split('dependencies {',1)[1] == gpath.read_text(encoding='utf-8').split('dependencies {',1)[1]
gpath.write_text(g,encoding='utf-8')
spath.write_text(strings,encoding='utf-8')
kpath.write_text(s,encoding='utf-8')
print('V92 created: OCR sites',len(changes),'service delta',len(s)-len(original),'bytes; no OCR policy changes.')
