# Learning representations by back-propagating errors

**Source** Nature · 1986-10-09 · [original](https://www.nature.com/articles/323533a0) · David E. Rumelhart (UC San Diego), Geoffrey E. Hinton (Carnegie Mellon University), Ronald J. Williams (UC San Diego)
**Difficulty** L4 · **Verdict** CORE

## Abstract

**17 years after [Perceptrons(690101)](690101_Perceptrons_An_Introduction_To_Computational_Geometry.md) triggered the AI Winter by proving the impossibility of XOR for the single-layer perceptron, this paper dissolves that impossibility by computing the error signal of hidden units in a multilayer network via chain-rule-based backpropagation, restoring the learnability of deep learning.**

This paper presents the **backpropagation algorithm** that made the training of multilayer neural networks possible. By propagating the output-layer error to all weights of the network through the chain rule, it shows that hidden units can automatically learn useful **internal representations**. Until then, multilayer networks were considered untrainable because there was no way to compute the error signal of hidden units; this paper solved that problem, laying the foundation for all subsequent deep learning.

## Progression
- **prev** [Perceptrons: An Introduction to Computational Geometry](690101_Perceptrons_An_Introduction_To_Computational_Geometry.md) · 690101
- **next** [ImageNet Classification with Deep Convolutional Neural Networks](120101_ImageNet_Classification_With_Deep_Convolutional_Neural_Networks.md) · 120101
- **next** [Deep Residual Learning for Image Recognition](151210_Deep_Residual_Learning_For_Image_Recognition.md) · 151210
- **next** [Geoffrey Hinton Nobel Prize Lecture: Boltzmann Machines](241208_geoffrey_hinton_nobel_lecture_boltzmann_machines.md) · 241208
- **next** [Approximation by Superpositions of a Sigmoidal Function](891201_Approximation_By_Superpositions_Of_A_Sigmoidal_Function.md) · 891201
- **next** [Gradient-Based Learning Applied to Document Recognition](981101_Gradient_Based_Learning_Applied_To_Document_Recognition.md) · 981101
