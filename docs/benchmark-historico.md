# Histórico de desempenho

Registro das rodadas completas, sempre com o mesmo roteiro, para comparar versões ao longo do tempo e pegar regressões. O método, os perfis com JFR e a explicação de cada otimização ficam em [benchmark.md](benchmark.md); aqui ficam só os números de cada rodada, a mais nova primeiro.

## Como rodar e registrar

```bash
# no HEAD e numa worktree da versão de comparação (a última rodada registrada ou o commit suspeito)
git worktree add --detach ../grox-base <commit>
for d in . ../grox-base; do (cd $d && ./gradlew :bench:installDist :bench:livros:installDist :sample-plain:installDist :sample-app:installDist); done
./gradlew -p bench/livros-grails bootJar
# com a máquina ociosa (load average < 1), cerca de 30 min
BASE=../grox-base bench/rodada.sh > rodada.log
bench/resumo.py rodada.log      # tabelas em Markdown para colar abaixo
```

- **O que a rodada mede:** a app de livros (`bench/livros`) no Grails 8, no Grox compat e no Grox puro (`sample-plain`), em texto, GSP com layout e JSON. São duas ordens intercaladas (ida e volta), com 64 conexões (20 s de aquecimento, 10 s de medição) e depois com 1 conexão. Depois, a `/usuario/index` do sample-app com login (4 consultas, tags, layout), com 1 e 64 conexões e o tempo de CPU por requisição. Com `BASE`, a versão de comparação entra intercalada com o HEAD em todas as medições.
- **Sempre em A/B:** a máquina e o JDK mudam entre rodadas, e os números absolutos de datas diferentes não se comparam. Por isso cada rodada mede também a anterior (ou o commit suspeito) nas mesmas condições.
- **O que conta como regressão:** o HEAD pior que a base nas duas ordens. Na prática, mais de 10% no p50 com 1 conexão (a métrica mais estável) ou mais de 15% em req/s com 64 conexões, que oscila mais. Se aparecer, abra um perfil com JFR (ver [benchmark.md](benchmark.md#o-que-o-profiling-mostrou-jfr)) antes de concluir.
- **Aquecimento:** o `run-logado.sh` aquece a página com 64 conexões (`JIT=60` s) antes de medir. Até 2026-11-27, ele media com 1 conexão logo depois de 30 s de aquecimento com 1 conexão, e o JIT ainda estava compilando. Nessa condição, o p50 da `/usuario/index` dava de 5 a 6 ms; aquecida, a mesma página fica em ~2 ms.
- **Quando rodar:** antes de fechar uma série de otimizações, depois de mudanças no caminho de toda requisição (Netty, segurança, despacho, sessão, GSP, tags, consultas) e ao atualizar Groovy, Netty, Hibernate ou o JDK.

## Linha do tempo

Números do HEAD de cada rodada. Compare só a tendência; a diferença entre rodadas vem também da máquina.

| Data | Commit | Texto compat (req/s, 64) | GSP compat (req/s, 64) | GSP compat (p50, 1) | `/usuario/index` (req/s, 1) |
|---|---|---:|---:|---:|---:|
| 2026-12-08 | Groovy 6.0.1 (sobre `422c8e7`) | 24.611 · 19.923 | 2.669 · 2.258 | 0,51 ms | 679 a 701 (medido à parte) |
| 2026-11-29 | proxy dos services e `params` (sobre `f8b9ffc`) | 39.875 · 33.194 | 9.137 · 8.241 | 0,44 a 0,48 ms | 869 a 893 |
| 2026-11-28 | `callTag` e índice do `interceptUrlMap` (sobre `7a64603`) | 36.704 · 34.341 | 8.120 · 4.444 | 0,46 ms | 865 a 873 |
| 2026-11-27 | `ab23e32` | 29.840 a 31.990 | 4.207 a 6.763 | 0,72 a 0,74 ms | 154 a 159 |
| 2026-11-27 (base) | `c7ccb7d` | 20.780 a 21.402 | 1.977 a 2.745 | 0,82 a 0,83 ms | 91 a 92 |
| 2026-10-10 | (ver [benchmark.md](benchmark.md#grails-x-grox-compat-x-grox-puro-2026-10-10)) | 17.893 a 18.474 | 1.676 a 2.193 | 0,88 a 1,09 ms | |

## 2026-12-08: Groovy 6.0.1 x `422c8e7` (Groovy 6.0.0)

- **Comparação:** HEAD só com o Groovy 6.0.1, que corrige o `getMethod` a cada atribuição de propriedade em `ScriptBytecodeAdapter.setProperty` (GROOVY-12489), contra a base `422c8e7`, no Groovy 6.0.0.
- **Ambiente:** JDK 27, 8 CPUs, Linux 7.3, logo depois de reiniciar a máquina (Dropbox e outros serviços sincronizando). Load 0,95 no início; durante a medição, 12 a 15, com picos de 29 e 32. Sem erros. Os números absolutos ficaram abaixo da rodada de 2026-11-29 nas duas versões, inclusive no Grails 8, por causa da máquina.

| req/s com 64 conexões (ida · volta) | Grails 8 | compat base | compat HEAD | puro base | puro HEAD |
|---|---:|---:|---:|---:|---:|
| Texto (`/ola/mundo`) | 9.343 · 4.663 | 40.018 · 19.660 | 24.611 · 19.923 | 13.764 · 17.342 | 10.512 · 10.620 |
| GSP com layout (`/livros`) | 1.413 · 738 | 2.239 · 2.905 | 2.669 · 2.258 | 1.828 · 2.008 | 2.442 · 1.805 |
| JSON (`/api/livros/7`) | 9.465 · 5.012 | 13.206 · 12.415 | 12.041 · 12.760 | 9.656 · 11.900 | 11.523 · 6.603 |

| p50 com 1 conexão (ms) | Grails 8 | compat base | compat HEAD | puro base | puro HEAD |
|---|---:|---:|---:|---:|---:|
| Texto | 0,22 · 0,31 | 0,26 · 0,27 | 0,28 · 0,27 | 0,27 · 0,27 | 0,27 · 0,26 |
| GSP com layout | 1,82 · 3,14 | 0,46 · 0,49 | 0,51 · 0,51 | 0,50 · 0,54 | 0,58 · 0,49 |
| JSON | 0,37 · 0,45 | 0,45 · 0,40 | 0,46 · 0,46 | 0,34 · 0,42 | 0,43 · 0,37 |

| | Grails 8 | compat base | compat HEAD | puro base | puro HEAD |
|---|---:|---:|---:|---:|---:|
| Até responder, com a JVM (s) | 18,4 · 23,4 | 8,8 · 11,8 | 11,2 · 10,4 | 10,0 · 11,1 | 10,0 · 9,5 |

`/usuario/index` do sample-app com login. Na rodada (base, HEAD, HEAD, base):

| | Conexões | req/s | p50 (ms) | CPU ms/req |
|---|---:|---:|---:|---:|
| base `422c8e7` | 1 | 812 · 772 | 1,14 · 1,18 | 1,07 · 1,14 |
| HEAD | 1 | 385 · 401 | 2,26 · 2,24 | 2,27 · 2,01 |
| base `422c8e7` | 64 | 3.804 · 3.451 | 13,69 · 14,67 | 1,69 · 1,76 |
| HEAD | 64 | 1.349 · 2.049 | 29,89 · 20,30 | 2,23 · 1,98 |

Medido de novo logo depois, à parte (`bench/run-logado.sh`, HEAD, base, HEAD, base):

| | Conexões | req/s | CPU ms/req |
|---|---:|---:|---:|
| base `422c8e7` | 1 | 690 · 649 | 1,28 · 1,38 |
| HEAD | 1 | 679 · 701 | 1,28 · 1,26 |
| base `422c8e7` | 64 | 2.864 · 2.706 | 2,00 · 2,07 |
| HEAD | 64 | 2.669 · 2.772 | 2,06 · 1,99 |

**O que a rodada mostrou:**

- **Sem regressão nem ganho mensurável.** Na app de livros, as diferenças entre base e HEAD mudam de lado entre a ida e a volta e ficam dentro do ruído desta máquina. No p50 com 1 conexão, o mais estável, as duas versões empatam.
- **`/usuario/index`:** na rodada, o HEAD saiu com metade da vazão nas duas medições, mas a diferença não se repetiu. Medidas à parte, em ordem alternada, as duas versões ficaram iguais (cerca de 680 req/s e 1,3 ms de CPU por requisição com 1 conexão). Também com JFR (perfil `profile`, 1 conexão) elas empataram: 666 req/s no HEAD e 618 na base. A queda na rodada coincidiu com serviços sincronizando logo depois de reiniciar a máquina; **não é regressão**.
- **Por que não há ganho:** nos dois perfis com JFR, nenhuma amostra tem `Class.getMethod` chamado pelo `ScriptBytecodeAdapter.setProperty`, nem na 6.0.0. Os contornos que já estavam no framework (`params` e `TagAttributes` em `@POJO`, `setResolveStrategy` no `where`) tiraram essas atribuições do caminho. A correção da 6.0.1 vale para o código dinâmico das apps: atribuições a propriedades de `Map` escritos em Groovy e, dentro de closures, até a POGOs com setter (~450 ns na 6.0.0).

## 2026-11-29: proxy dos services e `params` x `f8b9ffc`

- **Comparação:** HEAD com o proxy-subclasse gerado dos services, a cadeia de `ServiceAdvice` e o `params` em `@POJO` (ver [benchmark.md](benchmark.md#proxy-dos-services-gerado-e-params-sem-groovyobject-2026-11-29)), contra a base `f8b9ffc`.
- **Ambiente:** JDK 27, 8 CPUs, Linux 7.3. Máquina ociosa no início (load 0,84). Durante a medição, o load ficou em 12 a 15, com picos de 32 logo depois das rodadas com 64 conexões. Sem erros. Uma rodada anterior, às 23h20 de 2026-11-28, foi descartada porque outros builds rodaram na segunda metade dela: a mesma base caiu de 845 para 529 req/s.

| req/s com 64 conexões (ida · volta) | Grails 8 | compat base | compat HEAD | puro base | puro HEAD |
|---|---:|---:|---:|---:|---:|
| Texto (`/ola/mundo`) | 8.773 · 7.529 | 33.222 · 36.141 | 39.875 · 33.194 | 25.354 · 29.170 | 22.036 · 20.906 |
| GSP com layout (`/livros`) | 1.393 · 1.350 | 4.300 · 7.345 | 9.137 · 8.241 | 2.706 · 5.028 | 2.847 · 3.613 |
| JSON (`/api/livros/7`) | 9.063 · 7.981 | 14.817 · 15.370 | 17.043 · 15.927 | 15.982 · 15.124 | 15.242 · 14.810 |

| p50 com 1 conexão (ms) | Grails 8 | compat base | compat HEAD | puro base | puro HEAD |
|---|---:|---:|---:|---:|---:|
| Texto | 0,24 · 0,26 | 0,26 · 0,26 | 0,26 · 0,26 | 0,26 · 0,25 | 0,25 · 0,25 |
| GSP com layout | 2,15 · 2,34 | 0,50 · 0,48 | 0,44 · 0,48 | 0,50 · 0,50 | 0,49 · 0,49 |
| JSON | 0,42 · 0,42 | 0,37 · 0,35 | 0,34 · 0,34 | 0,34 · 0,35 | 0,32 · 0,32 |

| | Grails 8 | compat base | compat HEAD | puro base | puro HEAD |
|---|---:|---:|---:|---:|---:|
| Até responder, com a JVM (s) | 16,1 · 19,8 | 11,0 · 9,5 | 9,1 · 9,1 | 8,0 · 8,0 | 8,0 · 7,8 |

`/usuario/index` do sample-app com login (base, HEAD, HEAD, base):

| | Conexões | req/s | p50 (ms) | CPU ms/req |
|---|---:|---:|---:|---:|
| base `f8b9ffc` | 1 | 834 · 878 | 1,13 · 1,06 | 1,06 · 1,00 |
| HEAD | 1 | 893 · 869 | 1,04 · 1,07 | 1,03 · 1,02 |
| base `f8b9ffc` | 64 | 4.705 · 4.654 | 10,46 · 11,28 | 1,34 · 1,31 |
| HEAD | 64 | 4.960 · 4.757 | 10,39 · 10,83 | 1,27 · 1,32 |

**O que a rodada mostrou:**

- **`/usuario/index`:** +2% a +5% com 64 conexões e CPU igual ou um pouco menor. No perfil, o proxy e os interceptadores foram de 2,2% para 0,3% das amostras e o `getMethods` de 1,8% para 0,7%.
- **Compat:** GSP com 64 conexões de 4,3 a 7,3 mil para 8,2 a 9,1 mil req/s; p50 da GSP e do JSON com 1 conexão um pouco menores.
- **Puro, texto com 64 conexões:** abaixo da base nas duas ordens pela segunda rodada seguida (21 a 22 mil contra 25 a 29 mil). Medido à parte com 30 s de aquecimento e 15 s de medição, em 6 rodadas alternadas, ficou igual: HEAD 29,6, 33,7 e 36,2 mil; base 33,4, 30,4 e 35,6 mil req/s. Na rodada, o puro aquece só 20 s e oscila muito em texto com 64 conexões; **não é regressão**. Para essa linha, confie mais no p50 com 1 conexão, igual nas duas versões, ou meça à parte.

## 2026-11-28: `callTag` e índice do `interceptUrlMap` x `7a64603`

- **Comparação:** HEAD com as tags-método ligadas pelo `LambdaMetafactory`, o `AccessRuleIndex` e os últimos proxies por requisição (ver [benchmark.md](benchmark.md#tags-método-sem-reflexão-e-índice-do-intercepturlmap-2026-11-28)), contra a base `7a64603`. A base já inclui as rotas, as chamadas da GSP e as lambdas nativas.
- **Ambiente:** JDK 27, 8 CPUs, Linux 7.3. Máquina ociosa no início (load 0,5). Durante a medição, o load ficou em 13 a 16, com picos de 31 e 35 logo depois das rodadas com 64 conexões. Sem erros e sem respostas fora de 2xx.

| req/s com 64 conexões (ida · volta) | Grails 8 | compat base | compat HEAD | puro base | puro HEAD |
|---|---:|---:|---:|---:|---:|
| Texto (`/ola/mundo`) | 8.016 · 7.881 | 33.782 · 31.090 | 36.704 · 34.341 | 25.933 · 27.781 | 14.057 · 16.272 |
| GSP com layout (`/livros`) | 1.319 · 1.416 | 5.359 · 5.863 | 8.120 · 4.444 | 2.832 · 3.525 | 1.486 · 2.666 |
| JSON (`/api/livros/7`) | 8.938 · 8.995 | 14.993 · 15.825 | 15.839 · 15.225 | 12.984 · 14.825 | 11.495 · 15.122 |

| p50 com 1 conexão (ms) | Grails 8 | compat base | compat HEAD | puro base | puro HEAD |
|---|---:|---:|---:|---:|---:|
| Texto | 0,23 · 0,23 | 0,25 · 0,25 | 0,24 · 0,24 | 0,24 · 0,24 | 0,43 · 0,24 |
| GSP com layout | 2,37 · 2,23 | 0,48 · 0,48 | 0,46 · 0,46 | 0,45 · 0,48 | 0,56 · 0,51 |
| JSON | 0,40 · 0,39 | 0,35 · 0,34 | 0,33 · 0,34 | 0,73 · 0,32 | 0,61 · 0,32 |

| | Grails 8 | compat base | compat HEAD | puro base | puro HEAD |
|---|---:|---:|---:|---:|---:|
| Até responder, com a JVM (s) | 20,6 · 20,5 | 10,1 · 9,5 | 9,5 · 9,3 | 8,5 · 8,2 | 16,1 · 9,6 |

`/usuario/index` do sample-app com login (base, HEAD, HEAD, base; 60 s de aquecimento do JIT com 64 conexões antes):

| | Conexões | req/s | p50 (ms) | CPU ms/req |
|---|---:|---:|---:|---:|
| base `7a64603` | 1 | 838 · 829 | 1,10 · 1,12 | 1,06 · 1,06 |
| HEAD | 1 | 865 · 873 | 1,06 · 1,06 | 1,01 · 1,01 |
| base `7a64603` | 64 | 4.620 · 4.707 | 11,13 · 11,05 | 1,32 · 1,32 |
| HEAD | 64 | 4.800 · 4.725 | 10,39 · 10,24 | 1,29 · 1,29 |

**O que a rodada mostrou:**

- **`/usuario/index`:** +3% a +5% de vazão e −3% a −5% de CPU por página, nas duas ordens. É o `callTag` sem reflexão; o `interceptUrlMap` do sample-app tem só 19 regras.
- **Compat:** texto +9% com 64 conexões e p50 com 1 conexão um pouco menor em texto, GSP e JSON.
- **Puro, texto com 64 conexões:** abaixo da base nas duas ordens (14 a 16 mil contra 26 a 28 mil req/s), o que passaria do limite de regressão. A primeira subida do puro HEAD também demorou 16 s, contra 8 a 10 s nas outras, sinal de máquina ocupada naquele momento. Duas repetições só dessa rota não confirmaram a queda. Na primeira, na ordem base, HEAD, HEAD, base, a base deu 17.353 e 26.855 e o HEAD 20.502 e 24.044. Na segunda, na ordem HEAD, base, base, HEAD, com 15 s, o HEAD deu 27.007 e 26.090 e a base 28.142 e 28.595. A diferença que sobra, de 4% a 7%, fica dentro do ruído desta máquina. A rota de texto do puro só passa pelo `RouteContext` (`buildParams` em `@CompileStatic` e a lambda do `sessionProvider`), que ficou mais barato no perfil. **Conferir na próxima rodada.**
- **Contra o Grails 8:** texto com 1 conexão agora empata (0,24 contra 0,23 ms); GSP com layout é cerca de 5× mais rápida.

## 2026-11-27: `ab23e32` x `c7ccb7d`

- **Comparação:** HEAD `ab23e32` (herança de domain classes) contra a base `c7ccb7d`, o último commit antes da série de otimizações de 2026-11-26 e 27: tags em `@CompileStatic`, menos religação de call sites, HQL gerado em cache, construtor das domains e o caminho dos controllers em `@CompileStatic`.
- **Ambiente:** JDK 27, 8 CPUs, 21 GB, Linux 7.3. Máquina ociosa no início (load 0,97). Durante a medição, o load ficou em 10 a 14, que é o próprio gerador com 64 conexões mais o servidor. Grails 8.0.0, com o jar do `bootJar`. Sem erros e sem respostas fora de 2xx.

| req/s com 64 conexões (ida · volta) | Grails 8 | compat base | compat HEAD | puro base | puro HEAD |
|---|---:|---:|---:|---:|---:|
| Texto (`/ola/mundo`) | 10.082 · 8.344 | 21.402 · 20.780 | 31.990 · 29.840 | 23.716 · 24.383 | 30.666 · 28.729 |
| GSP com layout (`/livros`) | 1.582 · 1.476 | 1.977 · 2.745 | 6.763 · 4.207 | 3.682 · 2.106 | 6.364 · 4.184 |
| JSON (`/api/livros/7`) | 10.416 · 10.377 | 14.352 · 12.766 | 12.737 · 14.173 | 14.539 · 13.328 | 14.679 · 14.817 |

| p50 com 1 conexão (ms) | Grails 8 | compat base | compat HEAD | puro base | puro HEAD |
|---|---:|---:|---:|---:|---:|
| Texto | 0,22 · 0,21 | 0,33 · 0,32 | 0,31 · 0,31 | 0,31 · 0,30 | 0,30 · 0,30 |
| GSP com layout | 1,52 · 2,08 | 0,83 · 0,82 | 0,72 · 0,74 | 0,79 · 0,81 | 0,72 · 0,67 |
| JSON | 0,38 · 0,39 | 0,56 · 0,44 | 0,48 · 0,45 | 0,36 · 0,36 | 0,36 · 0,35 |

| | Grails 8 | compat base | compat HEAD | puro base | puro HEAD |
|---|---:|---:|---:|---:|---:|
| Até responder, com a JVM (s) | 16,7 · 18,8 | 10,6 · 8,4 | 8,2 · 9,1 | 8,7 · 8,0 | 8,5 · 7,9 |
| RSS no fim (MB) | 1.464 · 1.436 | 1.329 · 1.347 | 2.081 · 1.619 | 1.567 · 1.488 | 2.001 · 1.625 |

`/usuario/index` do sample-app com login (base, HEAD, HEAD, base). Atenção: as linhas com 1 conexão foram medidas antes do aquecimento com 64 conexões (ver acima) e incluem o JIT compilando; servem só para comparar base e HEAD da mesma rodada:

| | Conexões | req/s | p50 (ms) | CPU ms/req |
|---|---:|---:|---:|---:|
| base `c7ccb7d` | 1 | 91 · 92 | 11,05 · 10,83 | 18,71 · 20,55 |
| HEAD `ab23e32` | 1 | 159 · 154 | 6,19 · 6,32 | 11,74 · 13,66 |
| base `c7ccb7d` | 64 | 1.976 · 1.693 | 23,15 · 26,03 | 3,49 · 3,78 |
| HEAD `ab23e32` | 64 | 3.213 · 3.416 | 13,98 · 14,47 | 1,97 · 1,93 |

**O que a rodada mostrou:**

- **`/usuario/index`, a página mais próxima de uma tela real:** de 91 para 157 req/s com 1 conexão (+70%) e de 10,9 para 6,3 ms no p50. Com 64 conexões, de 1.835 para 3.315 req/s (+80%) e de 3,6 para 1,95 ms de CPU por requisição. É o efeito somado das tags, do HQL em cache, da religação e do caminho dos controllers. Com 1 conexão, a CPU por requisição inclui o JIT e o GC de fundo, divididos por poucas requisições; com 64 conexões ela é mais próxima do custo real.
- **Texto no compat:** +45% com 64 conexões. O caminho dos controllers em `@CompileStatic` deixou o compat no nível do puro, e a camada Grails não custa mais vazão em texto.
- **GSP com 64 conexões:** de 2 a 2,7 mil para 4,2 a 6,8 mil req/s, no compat e no puro. A oscilação entre as ordens é grande. No p50 com 1 conexão, que é mais estável, o ganho é de 10% a 15%.
- **JSON:** sem diferença fora do ruído, porque essa rota não passava pelas partes otimizadas.
- **Contra o Grails 8:** o compat faz cerca de 3,4× em texto, de 2,7× a 4,6× na GSP e 1,3× em JSON, e sobe na metade do tempo. Com 1 conexão, o Grails segue mais rápido em texto (0,21 contra 0,31 ms, por causa dos saltos de thread do Grox) e empata com o puro em JSON.
- **RSS:** o HEAD termina com mais memória residente na primeira ordem (2,0 a 2,1 GB, contra 1,3 a 1,6 GB). O heap padrão é 1/4 da RAM, e o HEAD atende o dobro de requisições na mesma janela, então o heap cresce mais antes de um GC completo. Não é uma medida de consumo. Para memória, ver a seção de memória em [benchmark.md](benchmark.md#memória-grails-x-grox-2026-10-31) (`bench/run-mem.sh`).
