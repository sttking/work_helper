# Deep Unsupervised Learning using Nonequilibrium Thermodynamics

**Source** ICML 2015 · 2015-03-12 · [original](https://arxiv.org/abs/1503.03585) · Jascha Sohl-Dickstein, Eric A. Weiss, Niru Maheswaranathan, Surya Ganguli (Stanford University, UC Berkeley)
**Difficulty** L4 · **Verdict** CORE

## Abstract

It proposes a generative model framework inspired by nonequilibrium statistical physics (nonequilibrium thermodynamics). The core idea is to define a **forward diffusion process** that gradually destroys the data distribution into noise, and to learn a **reverse process** that inverts this process. Because the forward process is designed to be tractable, training is stable, and learning the reverse process optimizes a variational lower bound. The work demonstrated generative feasibility experimentally on MNIST, CIFAR-10, and others. This paper is the **origin of the diffusion model paradigm** that DDPM (2020) later advanced substantially.

## Progression
- **prev** [Generative Adversarial Networks](140610_Generative_Adversarial_Networks.md) · 140610
- **next** [Denoising Diffusion Probabilistic Models](200619_Denoising_Diffusion_Probabilistic_Models.md) · 200619
- **next** [High-Resolution Image Synthesis with Latent Diffusion Models](211220_High_Resolution_Image_Synthesis_With_Latent_Diffusion_Models.md) · 211220
