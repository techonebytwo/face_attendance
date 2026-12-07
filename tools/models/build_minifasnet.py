"""Rebuild Minivision MiniFASNetV2 (Apache-2.0) as ONNX from the legacy .pth file, without PyTorch."""
import pickle, struct, sys, collections
import numpy as np, onnx
from onnx import helper, numpy_helper, TensorProto

DT = {'FloatStorage': np.float32, 'LongStorage': np.int64, 'IntStorage': np.int32, 'DoubleStorage': np.float64}

class Lazy:
    def __init__(self, key, offset, size, stride): self.key, self.offset, self.size, self.stride = key, offset, tuple(size), tuple(stride)

def load_legacy(path):
    f = open(path, 'rb')
    storages_meta = {}
    class U(pickle.Unpickler):
        def find_class(self, mod, name):
            if mod == 'torch._utils' and name == '_rebuild_tensor_v2':
                return lambda st, off, size, stride, *a: Lazy(st, off, size, stride)
            if mod == 'torch' and name in DT: return name
            if mod == 'collections' and name == 'OrderedDict': return collections.OrderedDict
            raise pickle.UnpicklingError(f'blocked {mod}.{name}')
        def persistent_load(self, pid):
            _, stype, key, _loc, size = pid[:5]
            storages_meta[key] = (stype, size); return key
    magic = pickle.load(f); proto = pickle.load(f); pickle.load(f)
    assert magic == 0x1950a86a20f9469cfc6c and proto == 1001, (magic, proto)
    sd = U(f).load()
    keys = pickle.load(f)
    data = {}
    for k in keys:
        n = struct.unpack('<q', f.read(8))[0]
        dt = DT[storages_meta[k][0]]
        data[k] = np.frombuffer(f.read(n * np.dtype(dt).itemsize), dtype=dt)
    out = {}
    for name, t in sd.items():
        a = data[t.key]
        arr = np.lib.stride_tricks.as_strided(a[t.offset:], shape=t.size, strides=[s * a.itemsize for s in t.stride]) if t.size else a[t.offset:t.offset+1].reshape(())
        out[name.replace('module.', '', 1)] = np.ascontiguousarray(arr)
    return out

KEEP = [32, 32, 103, 103, 64, 13, 13, 64, 13, 13, 64, 13, 13, 64, 13, 13, 64, 231, 231, 128, 231, 231, 128, 52,
        52, 128, 26, 26, 128, 77, 77, 128, 26, 26, 128, 26, 26, 128, 308, 308, 128, 26, 26, 128, 26, 26, 128, 512, 512]

class G:
    def __init__(self, w): self.w, self.nodes, self.inits, self.used, self.n = w, [], [], set(), 0
    def t(self, key, arr=None):
        a = self.w[key] if arr is None else arr
        if arr is None: self.used.add(key)
        name = key if arr is None else f'{key}__{self.n}'
        self.inits.append(numpy_helper.from_array(a.astype(np.float32) if a.dtype != np.int64 else a, name)); return name
    def node(self, op, ins, **attrs):
        self.n += 1; o = f'{op}_{self.n}'; self.nodes.append(helper.make_node(op, ins, [o], **attrs)); return o
    def conv(self, x, p, stride, pad, groups):
        w = self.w[p + '.weight']
        return self.node('Conv', [x, self.t(p + '.weight')], kernel_shape=list(w.shape[2:]), strides=[stride]*2, pads=[pad]*4, group=groups)
    def bn(self, x, p):
        for s in ('num_batches_tracked',): self.used.add(f'{p}.{s}')
        return self.node('BatchNormalization', [x, self.t(p+'.weight'), self.t(p+'.bias'), self.t(p+'.running_mean'), self.t(p+'.running_var')], epsilon=1e-5)
    def prelu(self, x, p):
        self.used.add(p + '.weight'); s = self.w[p + '.weight']
        return self.node('PRelu', [x, self.t(p + '.slope', s.reshape(-1, 1, 1))])
    def conv_block(self, x, p, stride, pad, groups):
        return self.prelu(self.bn(self.conv(x, p + '.conv', stride, pad, groups), p + '.bn'), p + '.prelu')
    def linear_block(self, x, p, stride, pad, groups):
        return self.bn(self.conv(x, p + '.conv', stride, pad, groups), p + '.bn')
    def depth_wise(self, x, p, stride, residual):
        y = self.conv_block(x, p + '.conv', 1, 0, 1)
        c2_in = self.w[p + '.conv_dw.conv.weight'].shape[0]
        y = self.conv_block(y, p + '.conv_dw', stride, 1, c2_in)
        y = self.linear_block(y, p + '.project', 1, 0, 1)
        return self.node('Add', [x, y]) if residual else y

def build(w):
    g = G(w); x = 'input'
    x = g.conv_block(x, 'conv1', 2, 1, 1)
    x = g.conv_block(x, 'conv2_dw', 1, 1, KEEP[1])
    x = g.depth_wise(x, 'conv_23', 2, False)
    for i in range(4): x = g.depth_wise(x, f'conv_3.model.{i}', 1, True)
    x = g.depth_wise(x, 'conv_34', 2, False)
    for i in range(6): x = g.depth_wise(x, f'conv_4.model.{i}', 1, True)
    x = g.depth_wise(x, 'conv_45', 2, False)
    for i in range(2): x = g.depth_wise(x, f'conv_5.model.{i}', 1, True)
    x = g.conv_block(x, 'conv_6_sep', 1, 0, 1)
    x = g.linear_block(x, 'conv_6_dw', 1, 0, KEEP[48])
    x = g.node('Flatten', [x], axis=1)
    x = g.node('Gemm', [x, g.t('linear.weight')], transB=1)
    x = g.bn(x, 'bn')
    x = g.node('Gemm', [x, g.t('prob.weight')], transB=1)
    probs = g.node('Softmax', [x], axis=1)
    g.nodes[-1].output[0] = 'live_probs'
    unused = set(w) - g.used
    assert not unused, f'unused weights: {unused}'
    graph = helper.make_graph(g.nodes, 'MiniFASNetV2_80x80',
        [helper.make_tensor_value_info('input', TensorProto.FLOAT, [1, 3, 80, 80])],
        [helper.make_tensor_value_info('live_probs', TensorProto.FLOAT, [1, 3])], g.inits)
    m = helper.make_model(graph, opset_imports=[helper.make_opsetid('', 13)], producer_name='face_attendance-convert')
    m.ir_version = 8
    onnx.checker.check_model(m); return m

if __name__ == '__main__':
    w = load_legacy(sys.argv[1])
    print(len(w), 'tensors; e.g.', [(k, v.shape) for k, v in list(w.items())[:3]])
    onnx.save(build(w), sys.argv[2]); print('saved', sys.argv[2])
