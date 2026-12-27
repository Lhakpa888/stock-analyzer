# Stock Research & Quant Trading Platform

## Project Overview

An intelligent stock research and quantitative trading platform designed to discover, analyze, validate, and simulate trading opportunities using data-driven strategies.

## Technology Stack
- **Backend:** Java, Spring Boot
- **Frontend:** React, TypeScript, Vite
- **Database:** PostgreSQL
- **Market Data:** Alpaca API
- **Testing:** JUnit 5, Playwright, Vitest

## Core Features

### Stock Analysis
- CAN SLIM stock screening
- Fundamental and technical analysis
- Financial health scoring
- Market regime detection
- Candlestick chart analysis

### Quantitative Research
- Historical candlestick pattern validation
- Directional bias analysis
- Momentum and breakout strategies
- Historical strategy backtesting
- Statistical confidence and risk analysis

### Trading Simulation
- Alpaca paper-trading integration
- Strategy performance tracking
- Risk management
- Trade entry and exit evaluation

## Development Roadmap

- [ ] Improve historical pattern validation and signal quality
- [ ] Strengthen out-of-sample strategy testing
- [ ] Research quantitative forecasting techniques
- [ ] Implement automated paper-trading workflows
- [ ] Improve strategy risk management
- [ ] Enhance the research dashboard
- [ ] Expand automated end-to-end testing
- [ ] Evaluate potential machine-learning integrations

## Java 21

The backend builds and runs on **Java 21 LTS**. The Gradle toolchain asks for Java 21, and Gradle finds an installed JDK 21 by itself in the usual places (on a Mac, `/Library/Java/JavaVirtualMachines`, which `/usr/libexec/java_home` lists).

Install JDK 21 on a Mac with either of these:

```bash
brew install --cask temurin@21
```

or download the Temurin 21 `.pkg` installer for macOS from https://adoptium.net/temurin/releases/?version=21 and run it.

Then check that Gradle sees it, and do a clean build:

```bash
/usr/libexec/java_home -v 21      # prints the JDK 21 folder
./gradlew -q javaToolchains       # should list a JDK 21
./gradlew clean test bootJar
```

If Gradle does not find the JDK (for example because it is in a folder Gradle does not search), point Gradle at it in your own `~/.gradle/gradle.properties`, not in the project's files:

```properties
org.gradle.java.installations.paths=/path/to/jdk-21/Contents/Home
```

Setting `JAVA_HOME` to the JDK 21 folder also works.

## Project Goal

Develop a reliable, transparent, and extensible quantitative research system that evaluates stock trading opportunities using reproducible analysis, realistic simulations, and statistical evidence.

**Status:** Active development

*Research and simulation only. Historical performance does not guarantee future results.*
