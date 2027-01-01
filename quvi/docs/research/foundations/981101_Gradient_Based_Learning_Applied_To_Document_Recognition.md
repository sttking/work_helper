# Gradient-Based Learning Applied to Document Recognition

**Source** Proceedings of the IEEE · 1998-11-01 · [original](https://ieeexplore.ieee.org/document/726791) · Yann LeCun, Léon Bottou, Yoshua Bengio, Patrick Haffner (AT&T Labs / Université de Montréal)
**Difficulty** L4 · **Verdict** CORE

## Abstract
Systematically demonstrates that gradient-based learning — applying the backpropagation algorithm to multilayer neural networks — can classify high-dimensional patterns (such as handwritten characters) with minimal preprocessing. **After backpropagation (Rumelhart et al., 1986) established the learning algorithm for multilayer networks, this paper specializes it to the CNN structure and carries it all the way to industrial-scale deployment.** Through the **LeNet-5** architecture, it designs a convolutional neural network (CNN) robust to 2D shape variation and reports its deployment in a real bank-check recognition system (processing millions of checks per day). It proposes **Graph Transformer Networks (GTN)** to enable global training of multi-module systems. Achieves an MNIST error rate below 1% with about 60,000 parameters.

### LeNet-5 Structure (7 layers)
```
Input (32×32×1)
  ↓
C1: Conv 5×5, 6 filters → 28×28×6
  ↓
S2: AvgPool 2×2 → 14×14×6
  ↓
C3: Conv 5×5, 16 filters → 10×10×16
  ↓
S4: AvgPool 2×2 → 5×5×16
  ↓
C5: Conv 5×5, 120 filters → 1×1×120
  ↓
F6: FC 84 neurons (tanh)
  ↓
Output: 10 classes (RBF)
```

### Key Design Principles
**1. Local Receptive Field**
- Each neuron observes only a partial region of the input → local feature extraction
- Drastically reduces the parameter count versus fully-connected

**2. Weight Sharing**
- The same filter is applied across the entire input → translation invariance
- Sufficient performance with 60,000 parameters — dozens of times fewer than fully-connected at the time

**3. Subsampling**
- Gradually reduces spatial resolution via average pooling
- Secures robustness to positional variation

**4. End-to-End Learning**
- Learns feature extraction and classification jointly via gradient in a single system
- No manual feature engineering required

## Progression
- **prev** [Learning representations by back-propagating errors](861009_Learning_Representations_By_Back_Propagating_Errors.md) · 861009
- **next** [ImageNet Classification with Deep Convolutional Neural Networks](120101_ImageNet_Classification_With_Deep_Convolutional_Neural_Networks.md) · 120101
- **next** [ImageNet Large Scale Visual Recognition Challenge](140901_ImageNet_Large_Scale_Visual_Recognition_Challenge.md) · 140901
- **next** [Deep learning](150528_Deep_Learning.md) · 150528
- **next** [Deep Residual Learning for Image Recognition](151210_Deep_Residual_Learning_For_Image_Recognition.md) · 151210
