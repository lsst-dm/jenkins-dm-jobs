package util

import javaposse.jobdsl.dsl.DslFactory
import javaposse.jobdsl.dsl.Job

class CleanBuild {
  String name
  String products
  String refs = ''
  Boolean buildDocs = false
  String cron = 'H 19 * * *'
  String buildConfig = 'scipipe-lsstsw-matrix'
  Object seedJob

  Job build(DslFactory dslFactory) {
    if (! name) {
      name = products
    }

    // Copy fields to locals: inside the closure a field name resolves against the
    // job being built first, which the Job DSL sandbox rejects.
    def repo = seedJob.scm.userRemoteConfigs.get(0).getUrl()
    def ref  = seedJob.scm.getBranches().get(0).getName()
    def cronSpec = cron
    def env = [
      PRODUCTS: products,
      REFS: refs,
      BUILD_DOCS: buildDocs,
      WIPE_CACHE: true,
      BUILD_CONFIG: buildConfig,
      NO_BINARY_FETCH: true,
      SAVE_CACHE: false,
    ]

    def j = dslFactory.pipelineJob(name) {
      properties {
        rebuild {
          autoRebuild()
        }
      }

      logRotator {
        daysToKeep(60)
        artifactDaysToKeep(60)
      }

      keepDependencies()

      if (cronSpec) {
        triggers {
          cron(cronSpec)
        }
      }

      environmentVariables(env)

      definition {
        cpsScm {
          scm {
            git {
              remote {
                url(repo)
              }
              branch(ref)
            }
          }
          scriptPath("pipelines/stack_os_matrix.groovy")
        }
      } // definition
    } // pipelineJob
  } // build
} // CleanBuild
