import groovy.transform.Field

node('jenkins-manager') {
  if (params.WIPEOUT) {
    deleteDir()
  }

  dir('jenkins-dm-jobs') {
    checkout([
      $class: 'GitSCM',
      branches: scm.getBranches(),
      userRemoteConfigs: scm.getUserRemoteConfigs(),
    ])
    notify = load 'pipelines/lib/notify.groovy'
    util = load 'pipelines/lib/util.groovy'
    scipipe = util.scipipeConfig() // needed for side effects
    sqre = util.sqreConfig() // needed for side effects
  }
}

notify.wrap {
  util.requireParams([
    'EUPS_TAG',
    'LTD_SLUG',
    'PUBLISH',
    'TEMPLATE_REF',
    'TEMPLATE_REPO',
  ])

  String eupsTag         = params.EUPS_TAG
  String ltdSlug         = params.LTD_SLUG
  Boolean publish        = params.PUBLISH
  String docTemplateRef  = params.TEMPLATE_REF
  String docTemplateRepo = util.githubSlugToUrl(params.TEMPLATE_REPO)

  // optional
  String relImage = params.RELEASE_IMAGE

  def dockerRegistry = scipipe.scipipe_release.docker_registry
  def dockerRepo = dockerRegistry.repo
  if (dockerRegistry.ghcr) {
    dockerRepo = "ghcr.io/${dockerRepo}"
  }
  relImage = relImage ?: "${dockerRepo}:al9-${eupsTag}"

  def run = {
    // The doc build and the docverse push must share one pod/workspace so that
    // docversePush can see the `_build/html` produced by runDocumenteer. Run both
    // inside a single release-image pod.
    util.insideK8sContainer(
      image: relImage,
      pull: false,
      // The doc build is lightweight and needs no dedicated disk, so back /j
      // with an emptyDir instead of a hyperdisk PVC. That sidesteps the
      // hyperdisk-balanced 4Gi minimum and lets us cap the workspace at 2Gi.
      emptyDirWorkspace: true,
      storage: '2Gi',
      cpuRequest: '1',
      cpuLimit: '2',
      memRequest: '2Gi',
      memLimit: '8Gi',
    ) {
      def docTemplateDir = "${pwd()}/doc_template"

      dir(docTemplateDir) {
        stage('build docs') {
          deleteDir()

          git([
            url: docTemplateRepo,
            branch: docTemplateRef,
          ])

          util.runDocumenteer(
            docTemplateDir: docTemplateDir,
            eupsTag: 'current',
          )
        } // stage

        stage('publish') {
          if (publish) {
            publishHTML([
              allowMissing: false,
              alwaysLinkToLastBuild: true,
              keepAll: true,
              reportDir: '_build/html',
              reportFiles: 'index.html',
              reportName: 'doc build',
              reportTitles: '',
            ])

            archiveArtifacts([
              artifacts: '_build/html/**/*',
              allowEmptyArchive: true,
              fingerprint: false,
            ])

            // DM-57069: temporary safety net -- keep pushing to LTD for the
            // first Docverse weekly. LTD runs first so the docs still get out
            // (via the LTD -> Docverse mirror) if the direct upload fails.
            // Docverse de-duplicates the mirrored copy. Remove after the
            // first good Docverse run.
            util.ltdPush(
              ltdProduct: "pipelines",
              repoSlug: "lsst/pipelines_lsst_io",
              ltdSlug: ltdSlug,
            )

            util.docversePush(
              org: 'rubin',
              project: 'pipelines',
              gitRef: ltdSlug,
              eupsTag: eupsTag,
            )
          } // if
        } // stage
      } // dir
    } // util.insideK8sContainer
  } // run

  timeout(time: 120, unit: 'MINUTES') {
    run()
  }
} // notify.wrap
