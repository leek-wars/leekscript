# Contributing

Thanks for your interest in LeekScript! Bug reports and pull requests are welcome.

- **Bugs**: open an issue with a minimal piece of LeekScript code, the `@version` it uses, what
  you expected and what you got. The [Leek Wars forum](https://leekwars.com/forum) works too.
- **Security issues**: never in a public issue, see [SECURITY.md](SECURITY.md).
- **Pull requests**: keep them focused, add a test in `src/test/java/test/` and run
  `gradle test` (Java 25) before submitting. The `master` branch is deployed to the game servers,
  so a change must not alter how existing AIs compile or behave (same results, same operation
  counts), except for the bug it fixes.

By contributing, you agree that your contribution is licensed under the [MIT License](LICENSE)
of this project, and you certify that you wrote it or have the right to submit it
([Developer Certificate of Origin](https://developercertificate.org/)): add a
`Signed-off-by: Your Name <email>` line to your commits (`git commit -s`).
