"""Removes weight tensors from the graph inputs of OpenCV Zoo's SFace ONNX (old MXNet export) so that
onnx2tf sees a single image input. Weights and the built-in normalisation ((x-127.5)*0.0078125) are unchanged."""
import sys, onnx
m = onnx.load(sys.argv[1]); g = m.graph
init = {i.name for i in g.initializer}
keep = [i for i in g.input if i.name not in init]
del g.input[:]; g.input.extend(keep)
onnx.checker.check_model(m); onnx.save(m, sys.argv[2])
print('inputs:', [i.name for i in g.input])
