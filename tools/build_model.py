"""Rebuilds app/src/main/assets from the public multilingual-e5-small model (MIT) and the topic lists here.

    pip install onnx onnxruntime 'tokenizers<1' numpy
    python tools/build_model.py <folder with tokenizer.json and int8.onnx>

tokenizer.json: huggingface.co/intfloat/multilingual-e5-small (onnx/)
int8.onnx:      huggingface.co/Xenova/multilingual-e5-small (onnx/model_int8.onnx)
"""
import hashlib, json, pathlib, sys, unicodedata
import numpy as np, onnx, onnxruntime as ort
from onnx import numpy_helper
from tokenizers import Tokenizer

SHA = {'tokenizer.json': '0b44a9d7b51c3c62626640cda0e2c2f70fdacdc25bbbd68038369d14ebdf4c39',
       'int8.onnx': '4d24e2bc01a447951524466ef533e52944bf48509e6552810bcee1a2711cb02c'}
src = pathlib.Path(sys.argv[1]); here = pathlib.Path(__file__).parent; out = here.parent / 'app/src/main/assets'
for name, want in SHA.items():
    assert hashlib.sha256((src / name).read_bytes()).hexdigest() == want, f'{name} is not the expected file'

spec = json.loads((src / 'tokenizer.json').read_text()); vocab = spec['model']['vocab']

def wanted(piece):
    """Latin and Indian scripts, digits and symbols. Dropping the rest halves the model."""
    for c in piece.replace('▁', ''):
        o = ord(c)
        if c.isascii() or 0x0900 <= o <= 0x09FF or 0x0B80 <= o <= 0x0D7F: continue
        if c.isalpha() or unicodedata.category(c).startswith('M'): return False
    return True

keep = [0, 1, 2, 3] + [i for i, (p, _) in enumerate(vocab) if i > 3 and p != '<mask>' and wanted(p)]
model = onnx.load(src / 'int8.onnx')
table = next(t for t in model.graph.initializer if t.dims and max(t.dims) > 200_000)
table.CopyFrom(numpy_helper.from_array(numpy_helper.to_array(table)[keep], table.name))
onnx.save(model, out / 'model.onnx')
(out / 'vocab.tsv').write_text(''.join(f'{vocab[i][0]}\t{vocab[i][1]:.4f}\n' for i in keep), encoding='utf-8')

spec['model']['vocab'] = [vocab[i] for i in keep]; spec['added_tokens'] = [t for t in spec['added_tokens'] if t['id'] < 4]
spec['truncation'] = spec['padding'] = None
tok = Tokenizer.from_str(json.dumps(spec)); tok.enable_truncation(96); run = ort.InferenceSession(str(out / 'model.onnx'))

def embed(text):
    ids = np.array([tok.encode('query: ' + text).ids], np.int64)
    feed = {'input_ids': ids, 'attention_mask': np.ones_like(ids), 'token_type_ids': np.zeros_like(ids)}
    v = run.run(None, {i.name: feed[i.name] for i in run.get_inputs()})[0][0].mean(0)
    return v / np.linalg.norm(v)

topics = json.loads((here / 'topics.json').read_text()); words = json.loads((here / 'words.json').read_text()); assert set(topics) == set(words)
phrases = [(name, p) for name, ps in topics.items() for p in ps]
np.stack([embed(p) for _, p in phrases]).astype('<f4').tofile(out / 'topics.bin')
(out / 'topics.txt').write_text(''.join(n + '\n' for n, _ in phrases), encoding='utf-8')
(out / 'words.tsv').write_text(''.join(f'{n}\t{words[n]}\n' for n in topics), encoding='utf-8')
print(f'{len(keep)} pieces, {len(topics)} topics, {len(phrases)} phrases')
