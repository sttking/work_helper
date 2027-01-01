# Going Deeper with Convolutions

**Source** CVPR 2015 (Google) · 2014-09-17 · [original](https://arxiv.org/abs/1409.4842) · Christian Szegedy, Wei Liu, Yangqing Jia, Pierre Sermanet, Scott Reed, Dragomir Anguelov, Dumitru Erhan, Vincent Vanhoucke, Andrew Rabinovich (Google, UNC, University of Michigan)
**Difficulty** L3 · **Verdict** CORE

## Abstract
Proposes **Inception (GoogLeNet)**, a deep CNN architecture that maximizes the efficiency of computational-resource utilization inside the network. **After AlexNet (2012) ignited the deep-CNN revolution, this paper dominates ILSVRC 2014 not by extending depth but through multi-scale parallel processing and parameter efficiency.** It introduces the **Inception module**, designed from the intuitions of the Hebbian principle and multi-scale processing, and the 22-layer GoogLeNet achieves SOTA on ILSVRC 2014 classification and detection. Despite a **12× reduction in parameters** versus AlexNet (5 million vs 60 million), it delivers far superior performance. Top-5 error rate **6.67%**.

### Inception Module
```
         Input
      ┌────┼────┬────┐
      │    │    │    │
   1×1  1×1  1×1  3×3
   conv conv conv MaxPool
      │    │    │    │
      │  3×3  5×5  1×1
      │  conv conv conv
      │    │    │    │
      └────┴────┴────┘
         Concatenate
         (Filter Concat)
```

**Key idea: simultaneous multi-scale processing**
- Performs 1×1, 3×3, 5×5 convolutions in parallel to capture features of varying sizes simultaneously
- Concatenates the results along the channel dimension
- The network **automatically selects the optimal receptive-field size** at each position

### Role of 1×1 Convolution
- **Dimensionality reduction**: a 1×1 conv before the 3×3 and 5×5 convolutions reduces the channel count, cutting computation
- Without this trick, the Inception module's computational cost would explode
- Inspired by Network-in-Network (Lin et al., 2013)

### Overall GoogLeNet Structure
| Feature | Figure |
|------|------|
| Total layers | 22 (trainable layers) |
| Parameter count | ~5 million (1/12 of AlexNet) |
| Number of Inception modules | 9 |
| Auxiliary classifiers | 2 (prevent vanishing gradients in middle layers) |
| Fully-connected layers | Replaced by Global Average Pooling |

### Auxiliary Classifiers
- Two additional classification heads placed in the middle of the network
- Mitigate the vanishing-gradient problem in deep networks
- Used only during training, removed at inference
- Later, ResNet's skip connection solved this problem more elegantly

## Progression
- **prev** [ImageNet Classification with Deep Convolutional Neural Networks](120101_ImageNet_Classification_With_Deep_Convolutional_Neural_Networks.md) · 120101
- **prev** [ImageNet Large Scale Visual Recognition Challenge](140901_ImageNet_Large_Scale_Visual_Recognition_Challenge.md) · 140901
- **next** [Batch Normalization: Accelerating Deep Network Training by Reducing Internal Covariate Shift](150211_Batch_Normalization_Accelerating_Deep_Network_Training.md) · 150211
- **next** [Deep Residual Learning for Image Recognition](151210_Deep_Residual_Learning_For_Image_Recognition.md) · 151210
