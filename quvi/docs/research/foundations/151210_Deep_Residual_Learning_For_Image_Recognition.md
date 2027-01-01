# Deep Residual Learning for Image Recognition

**Source** CVPR 2016 · 2015-12-10 · [original](https://arxiv.org/abs/1512.03385) · Kaiming He, Xiangyu Zhang, Shaoqing Ren, Jian Sun (Microsoft Research)
**Difficulty** L4 · **Verdict** CORE

## Abstract

Training deep neural networks is difficult because of the degradation problem (the phenomenon where accuracy actually drops as the network gets deeper). **To extend the deep CNN paradigm introduced by [ImageNet Classification with Deep Convolutional Neural Networks (120101)](120101_ImageNet_Classification_With_Deep_Convolutional_Neural_Networks.md) to 152 layers**, this paper proposes a **residual learning framework** that reformulates layers to learn a **residual function** relative to the input. It successfully trains a 152-layer-deep network on ImageNet (8× the depth of VGG, with lower complexity), achieving 1st place in ILSVRC 2015 classification (top-5 error 3.57%) and a 28% relative improvement on COCO object detection.

## Progression
- **prev** [ImageNet Classification with Deep Convolutional Neural Networks](120101_ImageNet_Classification_With_Deep_Convolutional_Neural_Networks.md) · 120101
- **prev** [ImageNet Large Scale Visual Recognition Challenge](140901_ImageNet_Large_Scale_Visual_Recognition_Challenge.md) · 140901
- **prev** [Going Deeper with Convolutions](140917_Going_Deeper_With_Convolutions.md) · 140917
- **prev** [Deep learning](150528_Deep_Learning.md) · 150528
- **prev** [Learning representations by back-propagating errors](861009_Learning_Representations_By_Back_Propagating_Errors.md) · 861009
- **prev** [Gradient-Based Learning Applied to Document Recognition](981101_Gradient_Based_Learning_Applied_To_Document_Recognition.md) · 981101
- **next** [Attention Is All You Need](170612_Attention_Is_All_You_Need.md) · 170612
- **next** [Mastering the game of Go with deep neural networks and tree search](160127_Mastering_The_Game_Of_Go_With_Deep_Neural_Networks_And_Tree_Search.md) · 160127
- **next** [The Lottery Ticket Hypothesis: Finding Sparse, Trainable Neural Networks](180309_The_Lottery_Ticket_Hypothesis.md) · 180309
- **next** [Denoising Diffusion Probabilistic Models](200619_Denoising_Diffusion_Probabilistic_Models.md) · 200619
- **next** [An Image is Worth 16x16 Words: Transformers for Image Recognition at Scale](201022_An_Image_Is_Worth_16x16_Words_Transformers_For_Image_Recognition.md) · 201022
- **next** [Learning Transferable Visual Models From Natural Language Supervision](210226_Learning_Transferable_Visual_Models_From_Natural_Language_Supervision.md) · 210226
