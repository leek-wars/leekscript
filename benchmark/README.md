# Banc de performance : LeekScript contre d'autres langages

Ce banc mesure la vitesse d'exécution de LeekScript sur des programmes variés, écrits à
l'identique en C++, Rust, Go, Java, Kotlin, C# (.NET), JavaScript (Node et Bun), Python (CPython et PyPy), PHP, Lua,
LuaJIT et Ruby.

```bash
gradle jar                              # construit leekscript.jar
python3 benchmark/bench.py              # vérifie et mesure tout
python3 benchmark/bench.py fib nbody    # quelques programmes
python3 benchmark/bench.py --check      # vérifie seulement les résultats
```

Les résultats bruts vont dans `benchmark/results/<machine>-<date>.json`. Un langage dont
l'outil n'est pas installé est sauté. Les chemins se règlent par variables d'environnement
(`CXX`, `RUSTC`, `GO`, `JAVA`, `JAVAC`, `KOTLINC`, `DOTNET`, `NODE`, `BUN`, `PYTHON`, `PYPY`, `PHP`, `LUA`, `LUAJIT`, `RUBY`). `LEEKSCRIPT_JAR` mesure
un autre `leekscript.jar`, pour comparer deux versions du compilateur. `LSBENCH_BUILD` choisit le dossier de
construction (plusieurs Go : programmes compilés, caches), et `LSBENCH_XMX` le tas maximal des JVM (10 Go par défaut).

## Les programmes

| Programme | Ce qu'il mesure |
|---|---|
| `fib` | Fibonacci récursif : appels de fonction et arithmétique entière |
| `collatz` | Plus longue suite de Collatz : arithmétique entière pure, sans structure de données |
| `sieve` | Crible d'Ératosthène : boucles serrées sur un grand tableau de booléens |
| `fannkuch` | Fannkuch-redux : permutations et retournements de petits tableaux d'entiers |
| `quicksort` | Tri rapide écrit à la main sur un million d'entiers |
| `sort_builtin` | Tri natif du langage sur deux millions d'entiers |
| `nbody` | Simulation du système solaire : calcul flottant sur des tableaux de réels |
| `spectral_norm` | Norme spectrale : appels de fonction en boucle serrée, divisions flottantes |
| `mandelbrot` | Ensemble de Mandelbrot : arithmétique flottante pure |
| `matrix_mult` | Produit de matrices 300×300 en tableaux de tableaux |
| `binary_trees` | Allocation de millions de petits nœuds, ramasse-miettes |
| `objects` | Classe `Vec2` : création d'objets, champs, appels de méthode |
| `closures` | `arrayMap`, `arrayFilter`, `arrayFoldLeft` avec des lambdas et une fermeture |
| `hashmap` | Dictionnaires à clés entières puis à clés chaînes |
| `strings` | Conversion en texte, `join`, `replace`, `split`, `indexOf`, concaténation |
| `bfs_grid` | Parcours en largeur sur une grille avec obstacles, le cœur d'une IA de combat |
| `astar` | A* sur grille avec un tas binaire écrit à la main |

Chaque dossier `programs/<nom>/` contient le même algorithme dans chaque langage
(`<nom>.leek`, `<nom>.cpp`, `<nom>.rs`, `<nom>.go`, `Main.java`, `<nom>.kt`, `Program.cs`, `<nom>.js`, `<nom>.py`,
`<nom>.php`, `<nom>.lua`, `<nom>.rb`) et `expected.txt`, le résultat attendu. LuaJIT suit Lua 5.1 : il lance le même
fichier `<nom>.lua`, sauf quand celui-ci utilise ce que la 5.1 n'a pas (division entière `//`, décalage
`<<`) ; le programme a alors sa version `<nom>.luajit.lua`, à ces seuls changements près.

## Règles d'écriture

- **Même algorithme, mêmes structures de données** dans chaque langage, écrit de façon
  idiomatique mais sans raccourci : pas de bibliothèque de calcul (numpy…), pas de fonction
  native qui ferait tout le travail, sauf dans `sort_builtin`, dont c'est le sujet.
- **Un seul résultat** : chaque programme affiche un entier de contrôle, comparé à
  `expected.txt` avant toute mesure. Un programme faux n'est pas mesuré.
- **Flottants** : seules des opérations exactes en IEEE 754 sont utilisées (`+ - * /` et
  `sqrt`), pour que tous les langages trouvent le même entier.
- **Aléatoire** : un générateur congruentiel identique partout (MINSTD,
  `seed = seed * 48271 % 2147483647`, graine 42), dont les produits restent exacts même en
  JavaScript.
- **LeekScript** : le même fichier tourne en version 1 et en version 4 du langage. Les
  tableaux partagés entre fonctions sont des variables `global`, la seule forme qui se
  comporte de la même façon dans toutes les versions. Un fichier `skip-v1` dans le dossier
  saute la version 1 (les classes n'existent pas en v1).

## Ce qui est mesuré

**Le temps d'exécution, à chaud et au premier passage**, mesuré dans le processus, sans le démarrage
de l'interpréteur ou de la machine virtuelle, comme le fait [Are We Fast Yet](https://github.com/smarr/are-we-fast-yet) :
chaque programme fait son calcul dans une fonction `run()` appelée plusieurs fois dans le même
processus, et chronomètre lui-même chaque appel avec l'horloge monotone de son langage
(`LSBENCH_RUNS=n` dans l'environnement ; temps en ns sur la sortie d'erreur, résultat de contrôle sur
la sortie standard). Deux mesures :

- **à chaud** : le régime établi, médiane des appels après le premier (10 appels par défaut,
  `--ls-runs`), une fois le code chauffé par le compilateur à la volée (JVM, V8, PyPy, LuaJIT, YJIT,
  .NET) ; c'est la situation d'une IA de combat, qui joue de nombreux combats sans changer, sa classe
  compilée restant chargée sur le serveur ;
- **premier passage** : le premier appel (médiane de plusieurs lancements), ce que voit une IA au
  premier tour de son premier combat ; il montre la chauffe.

Un appel doit refaire exactement le même travail que le précédent : l'état que modifie le calcul
(graine aléatoire, tableaux de nbody) est remis à son état de départ au début de `run()`. Le programme
vérifie que chaque appel rend le même résultat. En C++ et en Rust, `run()` est appelée à travers un
pointeur `volatile` ou `black_box`, pour que le compilateur ne réutilise pas le résultat d'un appel
précédent. La bibliothèque standard de Lua n'a pas d'horloge monotone précise : ses temps sont ceux du
processeur (`os.clock`), égaux au temps réel pour un programme qui calcule seul sur un cœur réservé.

Le temps du processus entier (démarrage compris) est relevé aussi, avec un programme vide
(`benchmark/empty/`) pour connaître le coût du démarrage.

**LeekScript en détail.** `runners/LSBench.java` charge (ou compile) le fichier puis l'exécute
plusieurs fois (`--runs`), et relève le premier passage, les passages suivants, les octets alloués et
le nombre d'**opérations** comptées, l'unité de la limite d'un tour de combat.

**Java en détail.** `runners/JavaBench.java` fait de même pour le Java : il charge la classe, puis
appelle son `main` plusieurs fois dans la même JVM.

**Kotlin en détail.** Le programme est compilé par `kotlinc` dans un processus neuf, comme `javac`, pour
la version de Java de la JVM qui le lance (`-jvm-target`, comme `javac` vise son JDK ; par défaut `kotlinc`
vise Java 8). `@file:JvmName("Main")` nomme sa classe `Main` : `JavaBench` l'appelle comme un programme Java,
avec la bibliothèque standard de Kotlin livrée avec le compilateur, sur la même JVM et avec les mêmes réglages.

**C# en détail.** `runners/CSBench.cs` fait de même pour le C# (appels de `Program.Main`) : le JIT de
.NET compile chaque méthode à son premier appel, puis la recompile optimisée quand elle est chaude
(compilation étagée), comme la JVM.
Le programme est compilé par `csc`, le compilateur du SDK .NET, en mode optimisé et dans un processus
neuf, comme `javac` (sans le serveur de compilation qu'utilise `dotnet build`).

**JavaScript, TypeScript et Python dans Leek Wars.** Les IA des joueurs peuvent aussi s'écrire en
JavaScript, TypeScript ou Python : elles tournent sur GraalJS et GraalPy, dans le bac à sable du jeu, avec des
compteurs d'opérations comme le LeekScript. Avec `LEEKWARS_GENERATOR` (la racine d'un checkout de
[leek-wars-generator](https://github.com/leek-wars/leek-wars-generator), après `gradle benchClasspath`), les
mêmes programmes `.js` et `.py` sont aussi mesurés ainsi, par le lanceur `test.ProgramBench` du générateur
(« JavaScript (Leek Wars) », « Python (Leek Wars) ») : leur propre lanceur est retiré, et chaque tour de combat
appelle `run()`. Une IA TypeScript est transpilée en JavaScript, puis tourne comme lui : elle n'a pas de ligne
à part.

- **premier passage** : du code neuf, comme une IA qu'on vient de modifier (le moteur ne l'a jamais compilé),
  premier appel d'un combat ;
- **à chaud** : le même code de combat en combat, qui garde le code compilé d'une source identique (trois
  combats, puis la médiane des appels d'un quatrième après le premier) ;
- le démarrage du contexte d'une IA est relevé à part (`startup_s`), hors des temps, comme le nombre
  d'**opérations** comptées par appel : la limite d'un tour de combat, pour comparer au LeekScript ce
  que coûte un même calcul. Leur processus est le lanceur de test du générateur : sa mémoire n'est pas
  celle d'une IA en combat, et n'est pas publiée.

**Go.** `go build` compile le programme vers un cache de construction. Chaque construction part d'un
cache qui ne contient que la bibliothèque standard déjà compilée : le programme est compilé, pas la
bibliothèque standard, comme avec g++ ou javac.

La compilation est aussi mesurée à part (`runners/LSCompileBench.java`), en bytecode écrit
directement (`-Dleekscript.bytecode=true`, sans javac) : dans une JVM neuve, puis en régime établi
(les programmes compilés à tour de rôle, premiers tours écartés).

**Programme déjà compilé.** Le LeekScript est compilé vers un cache disque à l'étape de construction
(comme javac pour Java), puis chaque lancement charge l'IA depuis ce cache sans compiler
(`LSBench --cache`). Il tourne en bytecode écrit directement (`-Dleekscript.bytecode=true`) et avec
les en-têtes d'objet compacts (`-XX:+UseCompactObjectHeaders`) ; les autres langages gardent leurs
réglages par défaut.

**Mémoire.** `runners/peak_rss.c` lance chaque commande et relève son pic de mémoire résidente
(runtime compris), à l'exécution comme à la compilation. Pour un processus Java, ce pic suit surtout la
marge que la JVM prend face au débit d'allocation ; `LSBench` relève donc aussi les **octets alloués**
par le premier passage du programme LeekScript (`allocated_mb`), qui suivent le travail de l'IA.

Dix variantes de LeekScript sont mesurées :

- **v5**, la nouvelle version du langage, en mode normal (non strict), le programme écrit comme le
  ferait un joueur qui veut du code rapide : `<nom>.v5.typed.leek` déclare les types de toutes ses
  variables, globales, paramètres, retours, tableaux et champs (`integer i = 0`, `global integer N = 300`,
  `Array<Array<real>> a = …`). En mode normal, une variable `var` reste dynamique (seuls les compteurs de
  boucle sont inférés) : écrits partout, les types donnent le même code natif qu'en strict ;
- **v5 strict**, le même algorithme en mode strict (`<nom>.v5.strict.leek`), où une variable `var` prend
  le type de sa première valeur ;
- **v5 sans comptage** et **v5 strict sans comptage** (`--no-counters`) : sans les compteurs
  d'opérations et de RAM qui limitent une IA en combat, pour mesurer le langage seul ;
- **v4**, la version actuelle ;
- **v4 strict**, le mode strict, où une variable `var` prend le type de sa première valeur :
  le compilateur produit alors du code sur des nombres natifs au lieu de valeurs génériques ;
- **v4 sans comptage** et **v4 strict sans comptage**, comme pour la v5 ;
- **v1**, la première version du langage, encore utilisée par beaucoup d'IA, et **v1 sans comptage**.

En v4 strict, deux choses changent l'écriture, et seulement elles : un conteneur vide
(`[]`, `[:]`) doit être déclaré avec son type (`Array<boolean> isPrime = []`), et une
variable initialisée par un entier reste un entier (`var total = 0` puis `total += 0.5`
laisse `total` à 0 : il faut écrire `var total = 0.0`). Quand un programme en a besoin, sa
version stricte est dans `<nom>.strict.leek`, à ces seules lignes près.

## Limites

- Chaque langage utilise les structures de sa bibliothèque standard, avec leurs réglages par défaut :
  la table de hachage de Rust, par exemple, hache ses clés avec SipHash (résistant aux attaques, plus
  lent sur des entiers que celle du C++).

- Un banc de petits programmes ne dit pas tout d'un langage : il mesure ces programmes-là.
- Le calcul de chaque programme est dans une fonction, `run()` : ses variables y sont locales, ce qui
  avantage les langages où une variable globale coûte plus cher qu'une locale (CPython, PHP).
- Les temps dépendent de la machine ; les rapports entre langages sont plus stables que les
  valeurs absolues. Pour des mesures propres, lancer sur une machine au repos, et épingler
  les cœurs (`taskset -c 0-3 python3 benchmark/bench.py`).
- C++ est compilé en `-O2` et Rust en `-C opt-level=2`, sans option propre au processeur ; Go et C#
  gardent les réglages par défaut de leur compilateur et de leur runtime. Ruby est lancé avec son
  compilateur à la volée YJIT (`ruby --yjit`) quand il l'a : il est alors nommé « Ruby (YJIT) ». PHP est lancé
  avec l'opcache et son JIT (`-d opcache.enable_cli=1 -d opcache.jit=tracing`), éteints par défaut en ligne de
  commande : il est alors nommé « PHP (JIT) ».
