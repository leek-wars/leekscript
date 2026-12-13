// Lance une commande et écrit sur stderr, en dernière ligne, le pic de mémoire résidente du processus
// (et des sous-processus qu'il a attendus) : « @peak_rss_kb <n> ». Le code de sortie est celui de la
// commande.
//
// Ce petit lanceur sert de parent à la commande : le pic que rend wait4 compte aussi la mémoire du
// parent recopiée par fork avant exec, et le script du banc (Python) pèse déjà ~15 Mo.
#include <stdio.h>
#include <sys/resource.h>
#include <sys/wait.h>
#include <unistd.h>

int main(int argc, char **argv) {
	if (argc < 2) {
		fprintf(stderr, "usage : peak_rss commande [arguments…]\n");
		return 2;
	}
	pid_t pid = fork();
	if (pid < 0) {
		perror("fork");
		return 2;
	}
	if (pid == 0) {
		execvp(argv[1], argv + 1);
		perror(argv[1]);
		_exit(127);
	}
	int status;
	struct rusage usage;
	if (wait4(pid, &status, 0, &usage) < 0) {
		perror("wait4");
		return 2;
	}
	fprintf(stderr, "\n@peak_rss_kb %ld\n", usage.ru_maxrss);
	return WIFEXITED(status) ? WEXITSTATUS(status) : 128 + WTERMSIG(status);
}
