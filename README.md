<img src="docs/leekscript-logo.svg" width="96" height="96" alt="LeekScript logo" align="right">

# LeekScript

[![CI](https://github.com/leek-wars/leekscript/actions/workflows/build.yml/badge.svg)](https://github.com/leek-wars/leekscript/actions/workflows/build.yml)

The programming language of [Leek Wars](https://leekwars.com), compiled to Java bytecode. It is
used by [leek-wars-generator](https://github.com/leek-wars/leek-wars-generator), the fight
engine, to run the players' AIs.

The language itself is documented in the game: [encyclopedia](https://leekwars.com/encyclopedia)
and in-game help of the editor.

## Versions of the language

Each AI picks its version with a pragma on its own line, `// @version:4` for example. Versions 1
to 4 are available to everyone, 4 being the default; version 5 is in development. The
`master` branch of this repository is what the Leek Wars servers run.

## Requirements

- Java 25 (a JDK: the compiler uses `javac`)
- Gradle 9.x, or the wrapper `./gradlew`

## Build

```
./gradlew jar
```

## Run LeekScript from the command line

```
java -jar leekscript.jar my_ai.leek      # run a file (includes are read from its folder)
java -jar leekscript.jar "return 1 + 2"  # run a snippet
java -jar leekscript.jar                 # interactive console, one line at a time
```

Operations and RAM are counted as in a fight, with the same limits. The exit code is 1 when
compilation or execution fails.

To run a program faster, outside of fights, turn the counters off (options go before the file):

```
java -jar leekscript.jar --no-counters my_ai.leek             # no operation or RAM counting
java -jar leekscript.jar --no-operation-counter my_ai.leek    # no operation counting, no operation limit
java -jar leekscript.jar --no-ram-counter my_ai.leek          # no RAM tracking, no RAM limit
```

`getOperations()` and `getUsedRAM()` then no longer reflect what the program does. Fights always count both.

## Tests

```
./gradlew test
```

## Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md), and [SECURITY.md](SECURITY.md) to report a vulnerability.

## License

[MIT](LICENSE). Developed by Dawyde & Pilow © 2012-2026.
