# Banc de performance : LeekScript contre d'autres langages

Ce banc mesure la vitesse d'exécution de LeekScript sur des programmes variés, écrits à
l'identique en C++, Java, JavaScript (Node), Python (CPython et PyPy), PHP et Lua.

```bash
gradle jar                              # construit leekscript.jar
python3 benchmark/bench.py              # vérifie et mesure tout
python3 benchmark/bench.py fib nbody    # quelques programmes
python3 benchmark/bench.py --check      # vérifie seulement les résultats
```

Les résultats bruts vont dans `benchmark/results/<machine>-<date>.json`. Un langage dont
l'outil n'est pas installé est sauté. Les chemins se règlent par variables d'environnement
(`CXX`, `JAVA`, `JAVAC`, `NODE`, `PYTHON`, `PYPY`, `PHP`, `LUA`). `LEEKSCRIPT_JAR` mesure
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
(`<nom>.leek`, `<nom>.cpp`, `Main.java`, `<nom>.js`, `<nom>.py`, `<nom>.php`, `<nom>.lua`) et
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

**LeekScript en détail.** `runners/LSBench.java` compile le fichier puis l'exécute, et
sépare :

- la **compilation** à froid (premier programme compilé par une JVM neuve) et à chaud
  (le compilateur déjà chargé, comme dans un serveur de combats qui compile des IA à la
  chaîne) ;
- le **premier passage** : ce que voit une IA au premier tour d'un combat ;
- les **passages suivants**, JIT de la JVM chaud (médiane de `--ls-runs` passages) ;
- le nombre d'**opérations** comptées, l'unité de la limite d'un tour de combat.

Quatre variantes de LeekScript sont mesurées :

- **v4**, la version actuelle ;
- **v4 strict**, le mode strict, où une variable `var` prend le type de sa première valeur :
  le compilateur produit alors du code sur des nombres natifs au lieu de valeurs génériques ;
- **v4 sans opérations**, avec le comptage des opérations coupé, pour isoler son coût ;
- **v1**, la première version du langage, encore utilisée par beaucoup d'IA.

En mode strict, deux choses changent l'écriture, et seulement elles : un conteneur vide
(`[]`, `[:]`) doit être déclaré avec son type (`Array<boolean> isPrime = []`), et une
variable initialisée par un entier reste un entier (`var total = 0` puis `total += 0.5`
laisse `total` à 0 : il faut écrire `var total = 0.0`). Quand un programme en a besoin, sa
version stricte est dans `<nom>.strict.leek`, à ces seules lignes près.

## Limites

- Un banc de petits programmes ne dit pas tout d'un langage : il mesure ces programmes-là.
- Les temps dépendent de la machine ; les rapports entre langages sont plus stables que les
  valeurs absolues. Pour des mesures propres, lancer sur une machine au repos, et épingler
  les cœurs (`taskset -c 0-3 python3 benchmark/bench.py`).
- C++ est compilé en `-O2`, sans option propre au processeur.
