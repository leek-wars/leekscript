# Banc de performance : LeekScript contre d'autres langages

Ce banc mesure la vitesse d'exécution de LeekScript sur des programmes variés, écrits à
l'identique en C++, Rust, Java, JavaScript (Node), Python (CPython et PyPy), PHP et Lua.

```bash
gradle jar                              # construit leekscript.jar
python3 benchmark/bench.py              # vérifie et mesure tout
python3 benchmark/bench.py fib nbody    # quelques programmes
python3 benchmark/bench.py --check      # vérifie seulement les résultats
```

Les résultats bruts vont dans `benchmark/results/<machine>-<date>.json`. Un langage dont
l'outil n'est pas installé est sauté. Les chemins se règlent par variables d'environnement
(`CXX`, `RUSTC`, `JAVA`, `JAVAC`, `NODE`, `PYTHON`, `PYPY`, `PHP`, `LUA`). `LEEKSCRIPT_JAR` mesure
un autre `leekscript.jar`, pour comparer deux versions du compilateur.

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
(`<nom>.leek`, `<nom>.cpp`, `<nom>.rs`, `Main.java`, `<nom>.js`, `<nom>.py`, `<nom>.php`, `<nom>.lua`) et
`expected.txt`, le résultat attendu.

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

**Le temps du processus**, du lancement à la fin, médiane de plusieurs lancements. Le
démarrage de l'interpréteur ou de la JVM est compris. `benchmark/empty/` mesure ce coût fixe
avec un programme vide.

**LeekScript en détail.** `runners/LSBench.java` charge (ou compile) le fichier puis l'exécute,
et sépare :

- le **premier passage** : ce que voit une IA au premier tour d'un combat ;
- les **passages suivants**, JIT de la JVM chaud (médiane de `--ls-runs` passages) ;
- le nombre d'**opérations** comptées, l'unité de la limite d'un tour de combat.

**Java en détail.** `runners/JavaBench.java` fait de même pour le Java : il charge la classe, puis
appelle son `main` plusieurs fois dans la même JVM (premier appel, puis appels suivants). Soustraire
le démarrage d'une JVM vide mesuré à part serait trompeur pour les programmes de quelques dizaines de
millisecondes, où l'écart entre deux séries de lancements dépasse le temps du programme.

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

Huit variantes de LeekScript sont mesurées :

- **v5**, et **v5 strict**, la nouvelle version du langage ; quand elle exige une autre écriture
  (les fonctions libres sur les tableaux, les chaînes ou les maths y deviennent des méthodes),
  le programme a sa version `<nom>.v5.leek`, à ces seuls changements près ; en strict, la version
  `<nom>.v5.strict.leek` déclare aussi les types des tableaux, des champs et des paramètres, comme le
  fait la version Java ;
- **v5 sans comptage** et **v5 strict sans comptage** (`--no-counters`) : sans les compteurs
  d'opérations et de RAM qui limitent une IA en combat, pour mesurer le langage seul ;
- **v4**, la version actuelle ;
- **v4 strict**, le mode strict, où une variable `var` prend le type de sa première valeur :
  le compilateur produit alors du code sur des nombres natifs au lieu de valeurs génériques ;
- **v4 sans opérations**, avec le comptage des opérations coupé, pour isoler son coût ;
- **v1**, la première version du langage, encore utilisée par beaucoup d'IA.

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
- Les temps dépendent de la machine ; les rapports entre langages sont plus stables que les
  valeurs absolues. Pour des mesures propres, lancer sur une machine au repos, et épingler
  les cœurs (`taskset -c 0-3 python3 benchmark/bench.py`).
- C++ est compilé en `-O2` et Rust en `-C opt-level=2`, sans option propre au processeur.
