# Physics references

* [PrismarineJS/prismarine-physics](https://github.com/PrismarineJS/prismarine-physics/tree/1667e81126f6bc372510b8a60d429948c7cdfe4e), MIT. Adapted legacy land movement, friction, jump impulse, Y-X-Z collision resolution and dual step-up candidates into SurvivorTickPhysics. License bundled in META-INF/manhunt-ai.
* [ParkourCalculatorMod](https://github.com/Leg0shii/ParkourCalculatorMod), reference for a future 1.12.2 vanilla-oracle comparison; not integrated.
* [Ghast](https://github.com/Crefax/ghast), Rust legacy movement reference; not integrated.
* Existing Baritone/Automatone adaptations remain attributed separately.

The tick model is not a full reproduction of Forge player travel: potion effects, modded physics, fluids, climbing and block-specific callbacks still need differential tests. No new runtime dependency is introduced.
