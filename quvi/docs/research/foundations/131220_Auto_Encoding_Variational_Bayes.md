# Auto-Encoding Variational Bayes

**Source** ICLR 2014 · 2013-12-20 · [original](https://arxiv.org/abs/1312.6114) · Diederik P. Kingma (Universiteit van Amsterdam), Max Welling (Universiteit van Amsterdam)
**Difficulty** L4 · **Verdict** CORE

## Abstract

Proposes the **Variational Autoencoder (VAE)** framework for efficiently performing posterior inference and learning in probabilistic models with continuous latent variables. The key contribution is the **reparameterization trick**, which transforms the stochastic sampling process into a differentiable operation, enabling end-to-end training via backpropagation. The encoder (inference network) and decoder (generative network) are trained jointly by maximizing the Evidence Lower Bound (ELBO). One of the three major generative-model paradigms alongside GAN and Diffusion, it is a core foundation for subsequent work such as World Models (2018) and [Latent Diffusion (211220)](211220_High_Resolution_Image_Synthesis_With_Latent_Diffusion_Models.md).

## Progression
- **next** [Generative Adversarial Networks](140610_Generative_Adversarial_Networks.md) · 140610
- **next** [World Models](180327_World_Models.md) · 180327
- **next** [Denoising Diffusion Probabilistic Models](200619_Denoising_Diffusion_Probabilistic_Models.md) · 200619
- **next** [High-Resolution Image Synthesis with Latent Diffusion Models](211220_High_Resolution_Image_Synthesis_With_Latent_Diffusion_Models.md) · 211220
